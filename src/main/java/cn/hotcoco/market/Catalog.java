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

    record Query(View view, Category category, String term, User seller, int sort, boolean desc, int offset) {
        static Query of(View view) { return new Query(view, null, "", null, 0, true, 0); }
        Query window(int n) { return new Query(view, category, term, seller, sort, desc, n); }
        Query order(int index, boolean reverse) { return new Query(view, category, term, seller, index, reverse, 0); }
        Query search(String keyword) { return new Query(view, category, clean(keyword, 64, true), seller, sort, desc, 0); }
        Query choose(Category type) { return new Query(view, type, term, seller, sort, desc, 0); }
        Query bySeller(User player) { return new Query(view, category, term, player, sort, desc, 0); }

        Query saleMode(View mode) {
            if (!view.publicShelf() || !mode.publicShelf()) throw new IllegalArgumentException("个人列表不能切换货架");
            return new Query(mode, category, term, seller, sort, desc, 0);
        }

        Query clearFilters() {
            return new Query(view.publicShelf() ? View.MARKET : view, null, term, seller, 0, true, 0);
        }
    }

    record Counts(Map<Category, Integer> fixed, Map<Category, Integer> auctions) {
        int count(View view, Category category) {
            return (view == View.AUCTIONS ? 0 : sum(fixed, category)) + (view == View.FIXED ? 0 : sum(auctions, category));
        }

        private int sum(Map<Category, Integer> values, Category category) {
            return category == null ? values.values().stream().mapToInt(Integer::intValue).sum() : values.getOrDefault(category, 0);
        }
    }

    record Page(Window<Lot> rows, int pickups, Counts counts, Map<Long, byte[]> previews) {}
    record Detail(Lot lot, byte[] data, Profile profile) {}
    record Quote(int rate, Rules rules) {}
    private static final String CATEGORY = "COALESCE(c.category,l.category)";
    private static final String FIELDS = "l.id,l.ver,l.phase,l.seller,l.seller_name,l.shop,"
        + "l.material,COALESCE(c.title,l.title) AS title," + CATEGORY + " AS category,l.qty,l.auction,l.price,l.rate,"
        + "l.increment_by,l.bidder,l.bidder_name,l.ends,l.recipient,l.sold_at";

    private static String source(MarketDb db) { return db.lots + " l LEFT JOIN " + db.cards + " c ON c.id=l.id"; }

    static Lot byId(MarketDb db, SqlSession tx, long id) throws SQLException {
        return tx.queryOne("SELECT " + FIELDS + " FROM " + source(db) + " WHERE l.id=?", Catalog::read, id)
            .orElseThrow(() -> new MarketException("商品不存在。"));
    }

    private static Lot read(ResultSet r) throws SQLException {
        String bidder = r.getString("bidder");
        return new Lot(r.getLong("id"), r.getLong("ver"), State.valueOf(r.getString("phase")),
            new User(UUID.fromString(r.getString("seller")), r.getString("seller_name")), r.getString("shop"),
            null, r.getString("material"), r.getString("title"),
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
            return new Detail(lot, bytes, Shops.profile(db, tx, lot.seller()));
        });
    }

    CompletableFuture<Quote> quote(User user) {
        return db.sql.transaction(tx -> new Quote(db.rate(tx), db.rules));
    }

    private int pickups(SqlSession tx, User player) throws SQLException {
        return count(tx, db.lots + " WHERE phase='READY' AND recipient=?", player.key());
    }
    CompletableFuture<Integer> waiting(User player) {
        return db.sql.transaction(tx -> pickups(tx, player));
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
            return new AccountView(Shops.profile(db, tx, player), null,
                count(tx, db.lots + " WHERE seller=? AND phase IN ('OPEN','CHARGING')", player.key()),
                pickups(tx, player), 0, (int) bought[0], (int) sold[0], bought[1], sold[1]);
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
            if (q.seller() != null) {
                from.append(" AND l.seller=?");
                args.add(q.seller().key());
            }
            if (!q.term().isBlank()) {
                from.append(" AND (COALESCE(c.keywords,l.keywords) LIKE ? ESCAPE '!' OR LOWER(l.seller_name) LIKE ? ESCAPE '!'");
                String match = like(q.term());
                args.addAll(List.of(match, match));
                if (q.view().history()) {
                    from.append(" OR LOWER(l.bidder_name) LIKE ? ESCAPE '!'");
                    args.add(match);
                }
                from.append(")");
            }
            var fixed = new EnumMap<Category, Integer>(Category.class);
            var auctions = new EnumMap<Category, Integer>(Category.class);
            record Group(Category type, boolean auction, int count) {}
            tx.query("SELECT " + CATEGORY + ",l.auction,COUNT(*) FROM " + from + " GROUP BY " + CATEGORY + ",l.auction",
                r -> new Group(Category.valueOf(r.getString(1)), r.getBoolean(2), r.getInt(3)), args.toArray())
                .forEach(group -> (group.auction() ? auctions : fixed).put(group.type(), group.count()));
            var counts = new Counts(fixed, auctions);
            if (q.view() == View.FIXED) from.append(" AND l.auction=0");
            if (q.view() == View.AUCTIONS) from.append(" AND l.auction=1");
            if (q.category() != null) {
                from.append(" AND ").append(CATEGORY).append("=?");
                args.add(q.category().name());
            }
            String sort = switch (q.sort()) {
                case 1 -> "l.price";
                case 2 -> "l.qty";
                case 3 -> "l.ends";
                default -> q.view().history() ? "l.sold_at" : "l.id";
            };
            int total = counts.count(q.view(), q.category());
            var result = db.window(tx, FIELDS, from.toString(), sort + (q.desc() ? " DESC" : " ASC") + ",l.id DESC",
                Catalog::read, q.offset(), total, args.toArray());
            var previews = new HashMap<Long, byte[]>();
            if (!result.items().isEmpty()) {
                Object[] ids = result.items().stream().map(Lot::id).toArray();
                String parameters = String.join(",", Collections.nCopies(ids.length, "?"));
                tx.query("SELECT id,preview FROM " + db.cards + " WHERE id IN (" + parameters + ") AND preview IS NOT NULL",
                    r -> Map.entry(r.getLong(1), r.getBytes(2)), ids)
                    .forEach(entry -> previews.put(entry.getKey(), entry.getValue()));
            }
            boolean home = q.view().publicShelf() && q.seller() == null;
            return new Page(result, home ? pickups(tx, player) : 0, counts, previews);
        });
    }
}
