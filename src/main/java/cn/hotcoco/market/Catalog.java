package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.MarketDb.count;
import static cn.hotcoco.market.MarketException.*;
import static cn.hotcoco.market.Model.*;

/** 列表只查轻量字段。翻页在一个 112 条的窗口内进行，只有看详情和实际取货才读原物。 */
final class Catalog {
    private final MarketDb db;
    Catalog(MarketDb db) { this.db = db; }

    enum View {
        MARKET("玩家市场"),
        FIXED("一口价"),
        AUCTIONS("拍卖场"),
        MINE("我的在售"),
        BIDS("我领先的拍卖"),
        PICKUP("领取箱"),
        BOUGHT("我的消费"),
        SOLD("我的售出");
        final String label;
        View(String label) { this.label = label; }
        boolean history() { return this == BOUGHT || this == SOLD; }
        boolean publicShelf() { return this == MARKET || this == FIXED || this == AUCTIONS; }
    }

    record Query(View view, Category category, String term, Shop shop, int sort, boolean desc, int offset) {
        static Query of(View view) { return new Query(view, null, "", null, 0, true, 0); }
        Query window(int n) { return new Query(view, category, term, shop, sort, desc, n); }
        Query order(int index, boolean reverse) { return new Query(view, category, term, shop, index, reverse, 0); }
        Query search(String keyword) {
            return new Query(view, category, clean(keyword, 64, true), shop, sort, desc, 0);
        }
        Query choose(Category type) { return new Query(view, type, term, shop, sort, desc, 0); }
        Query at(Shop filter) { return new Query(view, category, term, filter, sort, desc, 0); }

        // 切换出售方式时保留搜索、商铺、分类与排序，个人列表始终限定在自己的数据内。
        Query saleMode(View mode) {
            if (!view.publicShelf() || !mode.publicShelf()) throw new IllegalArgumentException("个人列表不能切换货架");
            return new Query(mode, category, term, shop, sort, desc, 0);
        }

        Query clearFilters() {
            return new Query(view.publicShelf() ? View.MARKET : view, null, term, shop, 0, true, 0);
        }
    }

    record Page(Window<Lot> rows, int invitations, int pickups, Map<Category, Integer> categories) {}
    record Detail(Lot lot, byte[] data, Profile profile, Shop shop) {}
    record Quote(Shop shop, int rate, Rules rules) {}
    private static final String FIELDS = "l.id,l.ver,l.phase,l.seller,l.seller_name,l.shop,s.title AS store_name,"
        + "l.material,l.title,l.category,l.qty,l.auction,l.price,l.rate,l.increment_by,l.bidder,l.bidder_name,"
        + "l.ends,l.recipient,l.sold_at";

    private static String source(MarketDb db) { return db.lots + " l LEFT JOIN " + db.shops + " s ON l.shop=s.id"; }

    static Lot byId(MarketDb db, SqlSession tx, long id) throws SQLException {
        return tx.queryOne("SELECT " + FIELDS + " FROM " + source(db) + " WHERE l.id=?", Catalog::read, id)
            .orElseThrow(() -> new MarketException("商品不存在。"));
    }

    private static Lot read(ResultSet r) throws SQLException {
        String bidder = r.getString("bidder");
        return new Lot(r.getLong("id"), r.getLong("ver"), State.valueOf(r.getString("phase")),
            new User(UUID.fromString(r.getString("seller")), r.getString("seller_name")), r.getString("shop"),
            r.getString("store_name"), r.getString("material"), r.getString("title"),
            Category.valueOf(r.getString("category")), r.getInt("qty"), r.getBoolean("auction"), r.getLong("price"),
            r.getInt("rate"), r.getLong("increment_by"),
            bidder == null ? null : new User(UUID.fromString(bidder), r.getString("bidder_name")), r.getLong("ends"),
            r.getString("recipient"), r.getLong("sold_at"));
    }

    CompletableFuture<Detail> detail(Lot shown) {
        return db.sql.transaction(tx -> {
            Lot lot = byId(db, tx, shown.id());
            require(lot.version() == shown.version() && lot.state() == State.OPEN, "这件商品已变化，请刷新列表。");
            var bytes = tx.queryOne("SELECT payload FROM " + db.lots + " WHERE id=?", r -> r.getBytes(1), lot.id())
                            .orElseThrow();
            var shop = lot.shopId() == null
                ? null
                : tx.queryOne("SELECT * FROM " + db.shops + " WHERE id=?", Shops::read, lot.shopId()).orElse(null);
            return new Detail(lot, bytes, Shops.profile(db, tx, lot.seller()), shop);
        });
    }

    CompletableFuture<Quote> quote(User user) {
        return db.sql.transaction(tx -> new Quote(Shops.mine(db, tx, user), db.rate(tx), db.rules));
    }

    private int pickups(SqlSession tx, User player) throws SQLException {
        return count(tx, db.lots + " WHERE phase='READY' AND recipient=?", player.key());
    }
    private int invitations(SqlSession tx, User player) throws SQLException {
        return count(tx, db.invites + " WHERE player=? AND expires>?", player.key(), db.clock.millis());
    }

    record Notices(int invitations, int pickups) {}

    CompletableFuture<Notices> notices(User player) {
        return db.sql.transaction(tx -> new Notices(invitations(tx, player), pickups(tx, player)));
    }

    CompletableFuture<AccountView> account(User player) {
        return db.sql.transaction(tx -> {
            var bought = tx.queryOne("SELECT COUNT(*),COALESCE(SUM(price),0) FROM " + db.lots
                                   + " WHERE recipient=? AND sold_at>0",
                               r -> new long[] {r.getLong(1), r.getLong(2)}, player.key())
                             .orElseThrow();
            var sold = tx.queryOne("SELECT COUNT(*),COALESCE(SUM(price-fee),0) FROM " + db.lots
                                 + " WHERE seller=? AND sold_at>0",
                             r -> new long[] {r.getLong(1), r.getLong(2)}, player.key())
                           .orElseThrow();
            return new AccountView(Shops.profile(db, tx, player), Shops.mine(db, tx, player),
                count(tx, db.lots + " WHERE seller=? AND phase IN ('OPEN','CHARGING')", player.key()),
                pickups(tx, player), invitations(tx, player), (int) bought[0], (int) sold[0], bought[1], sold[1]);
        });
    }

    private static String like(String term) {
        return "%" + fold(term).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    CompletableFuture<Window<Shop>> stores(String keyword, int start) {
        String match = like(clean(keyword, 64, true));
        String from = db.shops
            + (" WHERE ready=1 AND (title_key LIKE ? ESCAPE '!' OR LOWER(owner_name) LIKE ? ESCAPE '!' OR "
                + "LOWER(bio) LIKE ? ESCAPE '!')");
        return db.sql.transaction(tx ->
                db.window(tx, "*", from, "title_key,id", Shops::read, start, count(tx, from, match, match, match), match,
                match, match));
    }

    CompletableFuture<Page> browse(User player, Query q) {
        return db.sql.transaction(tx -> {
            var from = new StringBuilder(source(db) + " WHERE ");
            List<Object> args = new ArrayList<>();
            if (q.view() == View.PICKUP) {
                from.append("l.phase='READY' AND l.recipient=?");
                args.add(player.key());
            } else if (q.view().history()) {
                from.append(q.view() == View.SOLD ? "l.seller=?" : "l.recipient=?").append(" AND l.sold_at>0");
                args.add(player.key());
            } else {
                from.append("l.phase='OPEN' AND l.ends>?");
                args.add(db.clock.millis());
                switch (q.view()) {
                    case FIXED -> from.append(" AND l.auction=0");
                    case AUCTIONS -> from.append(" AND l.auction=1");
                    case MINE -> {
                        from.append(" AND l.seller=?");
                        args.add(player.key());
                    }
                    case BIDS -> {
                        from.append(" AND l.bidder=?");
                        args.add(player.key());
                    }
                    default -> {
                    }
                }
            }
            if (q.shop() != null) {
                from.append(" AND l.shop=?");
                args.add(q.shop().id());
            }
            if (!q.term().isBlank()) {
                from.append(" AND (l.keywords LIKE ? ESCAPE '!' OR LOWER(l.seller_name) LIKE ? ESCAPE '!'"
                    + " OR s.title_key LIKE ? ESCAPE '!'");
                String match = like(q.term());
                args.addAll(List.of(match, match, match));
                if (q.view().history()) {
                    from.append(" OR LOWER(l.bidder_name) LIKE ? ESCAPE '!'");
                    args.add(match);
                }
                from.append(")");
            }
            var categories = new EnumMap<Category, Integer>(Category.class);
            tx.query("SELECT l.category,COUNT(*) FROM " + from + " GROUP BY l.category",
                  r -> Map.entry(Category.valueOf(r.getString(1)), r.getInt(2)), args.toArray())
                .forEach(entry -> categories.put(entry.getKey(), entry.getValue()));
            if (q.category() != null) {
                from.append(" AND l.category=?");
                args.add(q.category().name());
            }
            String sort = switch (q.sort()) {
                case 1 -> "l.price";
                case 2 -> "l.qty";
                case 3 -> "l.ends";
                default -> q.view().history() ? "l.sold_at" : "l.id";
            };
            int total = q.category() == null ? categories.values().stream().mapToInt(Integer::intValue).sum()
                                             : categories.getOrDefault(q.category(), 0);
            var result = db.window(tx, FIELDS, from.toString(), sort + (q.desc() ? " DESC" : " ASC") + ",l.id DESC",
                Catalog::read, q.offset(), total, args.toArray());
            boolean home = q.view().publicShelf() && q.shop() == null;
            return new Page(result, home ? invitations(tx, player) : 0, home ? pickups(tx, player) : 0, categories);
        });
    }
}
