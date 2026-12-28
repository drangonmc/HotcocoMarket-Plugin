package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;
import cn.hotcoco.economy.api.Account;
import cn.hotcoco.economy.api.Economy;
import cn.hotcoco.economy.api.Order;
import cn.hotcoco.economy.api.Receipt;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static cn.hotcoco.market.Model.*;
import static cn.hotcoco.market.MarketException.require;

/**
 * 先记待办，后走钱包。扣款成功代表市场已托管资金，只有入账与退款会增加玩家余额。
 * 回执与发货、下一笔应付一起落库。断线后用原编号和原内容再次提交，钱包只执行一次。
 */
final class Payments {
    private final MarketDb db;
    private final Economy wallet;
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();
    private final Consumer<Alert> alerts;
    private final Consumer<Throwable> errors;

    Payments(MarketDb db, Economy wallet, Consumer<Alert> alerts, Consumer<Throwable> errors) {
        this.db = db;
        this.wallet = wallet;
        this.alerts = alerts;
        this.errors = errors;
    }

    Payment queue(SqlSession tx, Kind kind, String target, User player, long amount) throws SQLException {
        var p = new Payment(UUID.randomUUID(), kind, target, player, amount);
        tx.update("INSERT INTO " + db.payments + " (id,kind,target,player,username,amount,phase,due)"
                + " VALUES (?,?,?,?,?,?,'PENDING',?)",
            p.id().toString(), kind.name(), target, player.key(), player.name(), amount,
            db.clock.millis() + (p.credit() ? 0 : 15000));
        return p;
    }

    private static Payment read(ResultSet r) throws SQLException {
        return new Payment(UUID.fromString(r.getString("id")), Kind.valueOf(r.getString("kind")), r.getString("target"),
            new User(UUID.fromString(r.getString("player")), r.getString("username")), r.getLong("amount"));
    }

    CompletableFuture<Void> submit(Payment p) {
        if (p == null) return CompletableFuture.completedFuture(null); // 免费的店铺操作
        if (!running.add(p.id())) return CompletableFuture.failedFuture(new MarketException("这笔钱正在结算。"));
        var order =
            new Order(p.id(), p.credit() ? Order.Kind.DEPOSIT : Order.Kind.WITHDRAW, Account.player(p.player().id()),
                null, db.rules.coin().id(), p.amount(), "HotcocoMarket", p.kind() + " #" + p.target());
        return CompletableFuture.completedFuture(order)
            .thenCompose(wallet::post)
            .thenCompose(receipt -> {
                if (!receipt.order().equals(order)) {
                    return CompletableFuture.<Void>failedFuture(
                        new IllegalStateException("钱包回执与订单不符 " + p.id()));
                }
                return finish(p, receipt);
            })
            .whenComplete((v, error) -> running.remove(p.id()));
    }

    private CompletableFuture<Void> finish(Payment p, Receipt receipt) {
        boolean success = receipt.success();
        return db
            .write((tx, seq) -> {
                String phase = success ? "DONE" : p.credit() ? "BLOCKED" : "REJECTED";
                int n = tx.update("UPDATE " + db.payments + " SET phase=?,outcome=? WHERE id=? AND phase='PENDING'",
                    phase, receipt.status().name(), p.id().toString());
                if (n == 0) return false;
                switch (p.kind()) {
                    case CREATE, RENAME -> Shops.finish(db, tx, seq, p, success);
                    case LIST, REQUEST, RENEW, RELIST, RAISE -> Funding.finish(db, tx, seq, p, success);
                    case BUY, BID -> Listings.finish(db, this, tx, seq, p, success);
                    case REFUND, PAYOUT -> {
                        return Shops.profile(db, tx, p.player()).alerts();
                    }
                }
                return false;
            })
            .thenAccept(send -> {
                if (p.credit()) {
                    String reason = p.kind() == Kind.REFUND ? "托管退款到账" : "卖款到账";
                    if (send)
                        alerts.accept(new Alert(p.player(),
                            "商品 #" + p.target() + " · " + (success ? reason : "钱包未能入账，请联系管理员") + " "
                                + db.rules.money(p.amount())));
                    if (!success) errors.accept(new IllegalStateException("待补款 " + p.id() + " " + receipt.status()));
                } else if (!success) {
                    if (p.kind() == Kind.LIST)
                        throw new MarketException("上架费扣款失败，原物已退到领取箱。");
                    throw new MarketException(switch (receipt.status()) {
                        case INSUFFICIENT -> "余额不足，未扣款。";
                        case NOT_FOUND -> "钱包还未开户，请稍后重试。";
                        default -> "钱包拒绝了本次付款，未扣款。";
                    });
                } else if (p.kind() == Kind.BUY || p.kind() == Kind.BID) {
                    dispatch();
                }
            });
    }

    // 异常任务延后再查，避免一个坏单长期占据队首。正常时只查索引上的一小批待办。
    CompletableFuture<Void> pump() {
        long now = db.clock.millis();
        return db.sql
            .query("SELECT * FROM " + db.payments + " WHERE phase='PENDING' AND due<=? ORDER BY due,id LIMIT 24",
                Payments::read, now)
            .thenCompose(batch -> {
                if (batch.isEmpty()) return CompletableFuture.completedFuture(null);
                return db
                    .write((tx, seq) -> {
                        List<Payment> selected = new ArrayList<>();
                        for (var p : batch)
                            if (tx.update(
                                    "UPDATE " + db.payments + " SET due=? WHERE id=? AND phase='PENDING' AND due<=?",
                                    now + 30000, p.id().toString(), now)
                                == 1)
                                selected.add(p);
                        return selected;
                    })
                    .thenCompose(selected ->
                            CompletableFuture.allOf(selected.stream()
                                .map(p -> submit(p).exceptionally(error -> {
                                    if (!(error.getCause() instanceof MarketException)) errors.accept(error);
                                    return null;
                                }))
                                .toArray(CompletableFuture[]::new)));
            });
    }

    void dispatch() {
        pump().exceptionally(error -> {
            errors.accept(error);
            return null;
        });
    }

    CompletableFuture<List<String>> blocked() {
        return db.sql.query("SELECT * FROM " + db.payments + " WHERE phase='BLOCKED' ORDER BY due LIMIT 10",
            r -> r.getString("id") + " " + r.getString("username") + " #" + r.getString("target") + " "
                + db.rules.money(r.getLong("amount")) + " " + r.getString("outcome"));
    }

    // 只有钱包已经明确拒绝的入账才允许换新流水。旧记录留存，不能重复补发。
    CompletableFuture<Void> retry(UUID id) {
        return db
            .write((tx, seq) -> {
                var p = tx.queryOne("SELECT * FROM " + db.payments + " WHERE id=? AND phase='BLOCKED'", Payments::read,
                              id.toString())
                            .orElseThrow(() -> new MarketException("没有这笔待补款。"));
                require(p.credit(), "只允许重试入账。");
                tx.update("UPDATE " + db.payments + " SET phase='REPLACED' WHERE id=?", id.toString());
                return queue(tx, p.kind(), p.target(), p.player(), p.amount());
            })
            .thenCompose(this::submit);
    }
}
