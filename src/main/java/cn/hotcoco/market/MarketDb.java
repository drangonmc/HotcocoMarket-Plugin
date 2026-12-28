package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlDatabase;
import cn.hotcoco.api.sql.SqlSession;
import cn.hotcoco.api.sql.RowMapper;

import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;

/** 连接、队列及其生命周期全部归 HotcocoAPI。这里仅创建市场自己的表。 */
final class MarketDb {
    final SqlDatabase sql;
    final String meta, shops, people, invites, profiles, lots, payments, cards, offers;
    final String run = UUID.randomUUID().toString();
    final Clock clock;
    volatile Rules rules;
    volatile boolean paused;

    MarketDb(SqlDatabase sql, Rules rules, Clock clock) {
        this.sql = sql;
        this.rules = rules;
        this.clock = clock;
        meta = sql.table("settings");
        shops = sql.table("shops");
        people = sql.table("members");
        invites = sql.table("invites");
        profiles = sql.table("profiles");
        lots = sql.table("lots");
        cards = sql.table("cards_v3");
        offers = sql.table("offers_v3");
        payments = sql.table("payments");
    }

    CompletableFuture<Void> initialize() {
        var ddl = new ArrayList<String>();
        ddl.add("CREATE TABLE IF NOT EXISTS " + meta
            + (" (id INT PRIMARY KEY, seq BIGINT NOT NULL, currency VARCHAR(32) NOT NULL, scale_digits INT NOT "
                + "NULL)"));
        ddl.add("CREATE TABLE IF NOT EXISTS " + shops + """
                 (id VARCHAR(36) PRIMARY KEY, owner_id VARCHAR(36) NOT NULL UNIQUE, owner_name VARCHAR(40) NOT NULL,
                 title VARCHAR(64) NOT NULL, title_key VARCHAR(128) NOT NULL UNIQUE, bio VARCHAR(256) NOT NULL,
                 icon VARCHAR(80) NOT NULL, ready INT NOT NULL, ver BIGINT NOT NULL,
                 rename_to VARCHAR(64), rename_key VARCHAR(128), charge VARCHAR(36))
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + people + """
                 (player VARCHAR(36) PRIMARY KEY, username VARCHAR(40) NOT NULL, shop VARCHAR(36) NOT NULL, token BIGINT NOT NULL)
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + invites + """
                 (player VARCHAR(36) NOT NULL, username VARCHAR(40) NOT NULL, shop VARCHAR(36) NOT NULL,
                 expires BIGINT NOT NULL, token BIGINT NOT NULL, PRIMARY KEY(player,shop))
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + profiles + """
                 (player VARCHAR(36) PRIMARY KEY, bio VARCHAR(256) NOT NULL, invites INT NOT NULL, alerts INT NOT NULL)
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + lots + """
                 (id BIGINT PRIMARY KEY, ver BIGINT NOT NULL, phase VARCHAR(12) NOT NULL,
                 seller VARCHAR(36) NOT NULL, seller_name VARCHAR(40) NOT NULL, shop VARCHAR(36),
                 material VARCHAR(80) NOT NULL, title VARCHAR(160) NOT NULL, keywords VARCHAR(512) NOT NULL,
                 category VARCHAR(16) NOT NULL, qty INT NOT NULL, payload BLOB,
                 auction INT NOT NULL, price BIGINT NOT NULL, rate INT NOT NULL, increment_by BIGINT NOT NULL,
                 bidder VARCHAR(36), bidder_name VARCHAR(40), ends BIGINT NOT NULL, charge VARCHAR(36),
                 recipient VARCHAR(36), sold_at BIGINT NOT NULL DEFAULT 0, fee BIGINT NOT NULL DEFAULT 0,
                 session_id VARCHAR(36), changed BIGINT NOT NULL)
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + cards + """
                 (id BIGINT PRIMARY KEY, title VARCHAR(160) NOT NULL, keywords VARCHAR(512) NOT NULL,
                 category VARCHAR(16) NOT NULL, preview BLOB)
                """);
        // 可选扩展表。旧订单没有这一行，默认按原类型处理，无需重写历史交易。
        ddl.add("CREATE TABLE IF NOT EXISTS " + offers + """
                 (id BIGINT PRIMARY KEY, demand INT NOT NULL DEFAULT 0, listed BIGINT NOT NULL DEFAULT 0,
                  duration_ms BIGINT NOT NULL DEFAULT 0, listing_fee BIGINT NOT NULL DEFAULT 0,
                  proposed BIGINT NOT NULL DEFAULT 0, next_rate INT NOT NULL DEFAULT 0,
                  last_minute INT NOT NULL DEFAULT 0, supplier VARCHAR(36), supplier_name VARCHAR(40), supply BLOB)
                """);
        ddl.add("CREATE TABLE IF NOT EXISTS " + payments + """
                 (id VARCHAR(36) PRIMARY KEY, kind VARCHAR(12) NOT NULL, target VARCHAR(40) NOT NULL,
                 player VARCHAR(36) NOT NULL, username VARCHAR(40) NOT NULL, amount BIGINT NOT NULL,
                 phase VARCHAR(12) NOT NULL, outcome VARCHAR(32), due BIGINT NOT NULL)
                """);
        var chain = CompletableFuture.<Void>completedFuture(null);
        for (String statement : ddl) chain = chain.thenCompose(v -> sql.update(statement).thenApply(n -> null));
        String[][] indexes = {{lots, "live", "phase,ends"}, {lots, "seller", "seller,phase"},
            {lots, "target", "recipient,phase"}, {lots, "bidder", "bidder,phase"}, {lots, "shop", "shop,phase"},
            {lots, "sold", "sold_at"}, {payments, "due", "phase,due"}, {people, "team", "shop"},
            {invites, "roster", "shop,expires"}};
        for (var index : indexes) chain = chain.thenCompose(v -> index(index[0], index[1], index[2]));
        return chain.thenCompose(v -> sql.transaction(tx -> {
            String ignore = sql.dialect() == SqlDatabase.Dialect.SQLITE ? " ON CONFLICT(id) DO NOTHING"
                                                                        : " ON DUPLICATE KEY UPDATE id=id";
            tx.update("INSERT INTO " + meta + " (id,seq,currency,scale_digits) VALUES (1,0,?,?)" + ignore,
                rules.coin().id(), rules.coin().decimals());
            var ok = tx.queryOne("SELECT currency,scale_digits FROM " + meta + " WHERE id=1",
                row -> row.getString(1).equals(rules.coin().id()) && row.getInt(2) == rules.coin().decimals());
            require(ok.orElse(false), "币种或小数位已改变，请恢复原设置后重启。");
            return null;
        }));
    }

    private CompletableFuture<Void> index(String table, String suffix, String columns) {
        String name = sql.table("ix_" + suffix);
        String statement = "CREATE INDEX " + name + " ON " + table + " (" + columns + ")";
        if (sql.dialect() == SqlDatabase.Dialect.SQLITE) {
            return sql.update(statement.replace("INDEX ", "INDEX IF NOT EXISTS ")).thenApply(n -> null);
        }
        return sql
            .queryOne("SELECT 1 FROM information_schema.statistics WHERE table_schema=DATABASE()"
                    + " AND table_name=? AND index_name=? LIMIT 1",
                r -> true, table, name)
            .thenCompose(found ->
                    found.isPresent() ? CompletableFuture.completedFuture(null)
                                     : sql.update(statement).thenApply(n -> null));
    }

    @FunctionalInterface
    interface Write<T> {
        T apply(SqlSession tx, long seq) throws SQLException;
    }

    // 先写后读。短事务以同一行递增编号，避免多人抢同一件商品或同时占最后一个名额。
    // 永远不在这里等钱包、玩家或网络。读列表不经过这个写入口。
    <T> CompletableFuture<T> write(Write<T> action) {
        return sql.transaction(tx -> {
            tx.update("UPDATE " + meta + " SET seq=seq+1 WHERE id=1");
            long seq = tx.queryOne("SELECT seq FROM " + meta + " WHERE id=1", r -> r.getLong(1)).orElseThrow();
            return action.apply(tx, seq);
        });
    }

    void trading() { require(!paused, "市场暂停新交易，原有拍卖照常到期，仍可下架和领取。"); }

    static int count(SqlSession tx, String from, Object... args) throws SQLException {
        return tx.queryOne("SELECT COUNT(*) FROM " + from, r -> r.getInt(1), args).orElseThrow();
    }

    <T> Window<T> window(SqlSession tx, String columns, String source, String order, RowMapper<T> read, int start,
        int total, Object... args) throws SQLException {
        if (total == 0) return new Window<>(java.util.List.of(), 0, 0);
        int offset = total <= Window.SIZE ? 0 : Math.clamp(start / 28, 0, (total - 1) / 28) * 28;
        Object[] values = Arrays.copyOf(args, args.length + 2);
        values[args.length] = total <= Window.SIZE ? Window.SIZE : 28;
        values[args.length + 1] = offset;
        var rows = tx.query(
            "SELECT " + columns + " FROM " + source + " ORDER BY " + order + " LIMIT ? OFFSET ?", read, values);
        return new Window<>(rows, total, offset);
    }

    int rate(SqlSession tx) throws SQLException {
        var tax = rules.tax();
        return tax.rate(tax.floating()
                ? count(tx, lots + " WHERE sold_at>=? AND sold_at>0", clock.millis() - tax.window() * 60000L)
                : 0);
    }

    CompletableFuture<Status> status() {
        return sql.transaction(tx ->
                new Status(count(tx, lots + " WHERE phase='OPEN'"), count(tx, lots + " WHERE phase='READY'"),
                count(tx, payments + " WHERE phase='PENDING'"), count(tx, payments + " WHERE phase='BLOCKED'"),
                count(tx, lots + " WHERE phase IN ('HANDOFF','STAGING','SUPPLYING') AND session_id<>?", run), rate(tx)));
    }
}
