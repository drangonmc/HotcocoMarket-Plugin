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
        AUCTIONS("限时拍卖"),
        REQUESTS("定点收购"),
        DIRECTORY("店铺目录"),
        MINE("我的在售"),
        BIDS("我领先的拍卖"),
        PICKUP("领取箱"),
        BOUGHT("我的消费"),
        SOLD("我的售出");
        final String label;
        View(String label) { this.label = label; }
        boolean history() { return this == BOUGHT || this == SOLD; }
        boolean publicShelf() { return this == MARKET || this == FIXED || this == AUCTIONS || this == REQUESTS; }
    }

    record Query(View view, Set<Category> selected, String term, User seller, int sort, boolean desc, int offset) {
        Query { selected = Set.copyOf(selected); }
        static Query of(View view) { return new Query(view, Set.of(), "", null, 0, view != View.MINE, 0); }
        Query window(int n) { return new Query(view, selected, term, seller, sort, desc, n); }
        Query order(int index, boolean reverse) { return new Query(view, selected, term, seller, index, reverse, 0); }
        Query search(String keyword) { return new Query(view, selected, clean(keyword, 64, true), seller, sort, desc, 0); }
        Query choose(Category type) { return select(type == null ? Set.of() : Set.of(type)); }
        Query select(Set<Category> types) { return new Query(view, types, term, seller, sort, desc, 0); }
        Query bySeller(User player) { return new Query(view, selected, term, player, sort, desc, 0); }
        boolean filtered() { return !selected.isEmpty() && term.isBlank() && seller == null && view.publicShelf(); }

        Query saleMode(View mode) {
            if (!view.publicShelf() || !mode.publicShelf()) throw new IllegalArgumentException("个人列表不能切换货架");
            return new Query(mode, selected, term, seller, sort, desc, 0);
        }
        Query clearFilters() { return select(Set.of()); }
    }

    record Counts(Map<Category, Integer> data) {
        int count(Category type) { return data.getOrDefault(type, 0); }
        int total() { return data.values().stream().mapToInt(Integer::intValue).sum(); }
    }
    record Trader(User user, String bio, int fixed, int auctions, int requests) {}
    record Directory(Window<Trader> rows, int pickups) {}
    record Page(Window<Lot> rows, int pickups, Counts counts, Map<Long, byte[]> previews, String bio) {}
    record Detail(Lot lot, byte[] data, Profile profile) {}
    record Quote(int rate, Rules rules) {}
    private static final String CATEGORY = "COALESCE(c.category,l.category)";
    private static final String FIELDS = "l.id,l.ver,l.phase,l.seller,l.seller_name,l.shop,"
        + "l.material,COALESCE(c.title,l.title) AS title," + CATEGORY + " AS category,l.qty,l.auction,l.price,l.rate,"
        + "l.increment_by,l.bidder,l.bidder_name,l.ends,l.recipient,l.sold_at,"
        + "COALESCE(o.demand,0) AS demand,COALESCE(o.listed,l.id) AS listed";

    private static String source(MarketDb db) { return db.lots + " l LEFT JOIN " + db.cards + " c ON c.id=l.id LEFT JOIN " + db.offers + " o ON o.id=l.id"; }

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
            r.getString("recipient"), r.getLong("sold_at"), r.getBoolean("demand"), r.getLong("listed"));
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
                count(tx, db.lots + " WHERE seller=? AND phase IN ('OPEN','CHARGING','SUPPLYING')", player.key()),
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

    CompletableFuture<Directory> directory(User viewer, String keyword, int sort, boolean desc, int start) {
        String where = " FROM " + db.lots + " l LEFT JOIN " + db.offers + " o ON o.id=l.id"
            + " WHERE l.phase='OPEN' AND l.ends>? AND l.seller<>? GROUP BY l.seller";
        String people = "(SELECT l.seller,MAX(l.id) AS last_id,MAX(COALESCE(o.listed,l.id)) AS latest,MIN(l.price) AS lowest,"
            + "SUM(CASE WHEN l.auction=0 AND COALESCE(o.demand,0)=0 THEN 1 ELSE 0 END) AS fixed_count,"
            + "SUM(l.auction) AS auc_count,SUM(COALESCE(o.demand,0)) AS request_count" + where + ") a"
            + " JOIN " + db.lots + " n ON n.id=a.last_id";
        String from = people + " LEFT JOIN " + db.profiles + " p ON p.player=a.seller"
            + " WHERE LOWER(n.seller_name) LIKE ? ESCAPE '!'";
        return db.sql.transaction(tx -> {
            Object[] params = {db.clock.millis(), viewer.key(), like(clean(keyword, 64, true))};
            int total = count(tx, from, params);
            String order = (sort == 0 ? "a.latest" : "a.lowest") + (desc ? " DESC" : " ASC") + ",a.seller";
            var result = db.window(tx, "a.*,n.seller_name,p.bio", from, order, r ->
                new Trader(new User(UUID.fromString(r.getString("seller")), r.getString("seller_name")),
                    Objects.toString(r.getString("bio"), ""), r.getInt("fixed_count"), r.getInt("auc_count"),
                    r.getInt("request_count")), start, total, params);
            return new Directory(result, pickups(tx, viewer));
        });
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
            if (q.view() == View.FIXED) from.append(" AND l.auction=0 AND COALESCE(o.demand,0)=0");
            if (q.view() == View.AUCTIONS) from.append(" AND l.auction=1");
            if (q.view() == View.REQUESTS) from.append(" AND o.demand=1");
            boolean personal = q.view() == View.MINE || q.seller() != null;
            if (!q.term().isBlank() && !personal) {
                String match = like(q.term());
                from.append(" AND (LOWER(COALESCE(c.title,l.title)) LIKE ? ESCAPE '!'");
                args.add(match);
                if (q.view().history()) {
                    from.append(" OR LOWER(l.seller_name) LIKE ? ESCAPE '!' OR LOWER(l.bidder_name) LIKE ? ESCAPE '!'");
                    args.add(match);
                    args.add(match);
                }
                from.append(")");
            }
            var grouped = new EnumMap<Category, Integer>(Category.class);
            tx.query("SELECT " + CATEGORY + ",COUNT(*) FROM " + from + " GROUP BY " + CATEGORY,
                r -> Map.entry(Category.valueOf(r.getString(1)), r.getInt(2)), args.toArray())
                .forEach(row -> grouped.put(row.getKey(), row.getValue()));
            var counts = new Counts(grouped);
            boolean filter = q.filtered();
            if (filter) {
                from.append(" AND ").append(CATEGORY).append(" IN (")
                    .append(String.join(",", Collections.nCopies(q.selected().size(), "?"))).append(")");
                q.selected().forEach(category -> args.add(category.name()));
            }
            String sort = q.view().history() ? "l.sold_at" : q.sort() == 1 && !personal ? "l.price" : "listed";
            int total = filter ? q.selected().stream().mapToInt(counts::count).sum() : counts.total();
            var result = db.window(tx, FIELDS, from.toString(), sort + (!personal && q.desc() ? " DESC" : " ASC") + ",l.id DESC",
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
            String bio = q.seller() == null ? "" : Shops.profile(db, tx, q.seller()).bio();
            return new Page(result, home ? pickups(tx, player) : 0, counts, previews, bio);
        });
    }
}
