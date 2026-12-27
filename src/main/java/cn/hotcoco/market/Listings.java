package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.MarketDb.count;
import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;

/** 每个编号代表一份原物。改价、抢购、出价、领取都核对画面中的版本。 */
final class Listings {
    private final MarketDb db;
    private final Payments payments;
    Listings(MarketDb db, Payments payments) {
        this.db = db;
        this.payments = payments;
    }

    CompletableFuture<Long> stage(Draft draft) {
        return db.write((tx, seq) -> {
            db.trading();
            var rules = db.rules;
            var goods = draft.goods();
            require(rules.equals(draft.rules()) && draft.rate() == db.rate(tx), "规则或税率已变化，请重新确认上架。");
            rules.checkPrice(draft.price());
            require(!rules.denied().contains(goods.material()), "本服禁止寄售该物品。");
            require(goods.data().length > 0 && goods.data().length <= rules.maxBytes() && goods.quantity() > 0,
                "物品数据超出限制，试试减少携带的内容。");
            if (draft.auction())
                require(rules.auctions() && draft.auctionMinutes() >= rules.minMinutes()
                        && draft.auctionMinutes() <= rules.maxMinutes(),
                    "拍卖时长不合适或已停止新拍卖。");
            require(draft.shopId() == null, "商铺正在加紧更新中，请使用个人寄售。");
            require(
                count(tx, db.lots + " WHERE seller=? AND phase IN ('OPEN','STAGING','CHARGING')", draft.seller().key())
                    < rules.maxListings(),
                "在售数量已达上限。");
            long now = db.clock.millis();
            long ends = now + (draft.auction() ? draft.auctionMinutes() * 60000L : rules.hours() * 3600000L);
            tx.update("INSERT INTO " + db.lots + """
                     (id,ver,phase,seller,seller_name,shop,material,title,keywords,category,qty,payload,
                     auction,price,rate,increment_by,ends,session_id,changed)
                     VALUES (?,?,'STAGING',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, seq, seq, draft.seller().key(), draft.seller().name(),
                draft.shopId(), goods.material(), goods.title(), goods.keywords(), goods.category().name(),
                goods.quantity(), goods.data(), draft.auction() ? 1 : 0, draft.price(), draft.rate(), rules.step(),
                ends, db.run, now);
            ItemIndex.insert(db, tx, seq, goods.card());
            return seq;
        });
    }

    /** 只有已从背包取出的物品才变为可购买。若此时已离店，保留为个人寄售。 */
    CompletableFuture<Void> staged(long id, boolean taken) {
        return db.write((tx, seq) -> {
            finishStage(tx, id, seq, taken, db.run);
            return null;
        });
    }

    private void finishStage(SqlSession tx, long id, long seq, boolean taken, String session) throws SQLException {
        int changed;
        if (!taken) {
            tx.update("DELETE FROM " + db.cards + " WHERE id=?", id);
            changed =
                tx.update("DELETE FROM " + db.lots + " WHERE id=? AND phase='STAGING' AND session_id=?", id, session);
        } else
            changed = tx.update("UPDATE " + db.lots + " SET phase='OPEN',ver=?,changed=?,session_id=NULL,"
                    + "shop=CASE WHEN EXISTS (SELECT 1 FROM " + db.people + " m WHERE m.player=" + db.lots
                    + ".seller AND m.shop=" + db.lots
                    + ".shop) THEN shop ELSE NULL END WHERE id=? AND phase='STAGING' AND session_id=?",
                seq, db.clock.millis(), id, session);
        require(changed == 1, "这次上架已处理。");
    }

    private Lot active(SqlSession tx, Lot shown) throws SQLException {
        var live = Catalog.byId(db, tx, shown.id());
        require(live.version() == shown.version() && live.state() == State.OPEN && live.ends() > db.clock.millis(),
            "商品已成交、被改价或已过期，请刷新。");
        return live;
    }

    CompletableFuture<Void> purchase(User buyer, Lot shown, long amount) {
        return db
            .write((tx, seq) -> {
                db.trading();
                Lot lot = active(tx, shown);
                require(!lot.mine(buyer), "不能购买自己上架的商品。");
                if (lot.auction()) {
                    require(lot.bidder() == null || !lot.bidder().id().equals(buyer.id()), "你已经是最高出价者。");
                    require(amount >= lot.nextBid(), "出价未达到最低要求。");
                    db.rules.checkPrice(amount);
                } else
                    require(amount == lot.price(), "价格已变动。");
                var p =
                    payments.queue(tx, lot.auction() ? Kind.BID : Kind.BUY, String.valueOf(lot.id()), buyer, amount);
                tx.update("UPDATE " + db.lots + " SET phase='CHARGING',ver=?,charge=?,changed=? WHERE id=?", seq,
                    p.id().toString(), db.clock.millis(), lot.id());
                return p;
            })
            .thenCompose(payments::submit);
    }

    static void finish(MarketDb db, Payments payments, SqlSession tx, long seq, Payment p, boolean paid)
        throws SQLException {
        var lot = Catalog.byId(db, tx, Long.parseLong(p.target()));
        int n = tx.update("UPDATE " + db.lots + " SET charge=NULL,phase='OPEN',ver=?,changed=?"
                + " WHERE id=? AND phase='CHARGING' AND charge=?",
            seq, db.clock.millis(), lot.id(), p.id().toString());
        if (n != 1) throw new SQLException("商品付款关联异常 " + p.id());
        if (!paid) return;
        if (p.kind() == Kind.BID) {
            refund(payments, tx, lot);
            tx.update("UPDATE " + db.lots + " SET price=?,bidder=?,bidder_name=? WHERE id=?", p.amount(),
                p.player().key(), p.player().name(), lot.id());
        } else
            sold(db, payments, tx, seq, lot, p.player());
    }

    private static void refund(Payments payments, SqlSession tx, Lot lot) throws SQLException {
        if (lot.bidder() != null) payments.queue(tx, Kind.REFUND, String.valueOf(lot.id()), lot.bidder(), lot.price());
    }

    private static void sold(MarketDb db, Payments payments, SqlSession tx, long seq, Lot lot, User buyer)
        throws SQLException {
        long now = db.clock.millis();
        tx.update("UPDATE " + db.lots
                + (" SET phase='READY',recipient=?,bidder=?,bidder_name=?,sold_at=?,fee=?,ver=?,changed=? "
                    + "WHERE id=?"),
            buyer.key(), buyer.key(), buyer.name(), now, lot.fee(), seq, now, lot.id());
        payments.queue(tx, Kind.PAYOUT, String.valueOf(lot.id()), lot.seller(), lot.price() - lot.fee());
    }

    private void returned(SqlSession tx, long seq, Lot lot) throws SQLException {
        refund(payments, tx, lot);
        tx.update("UPDATE " + db.lots
                + (" SET phase='READY',recipient=seller,bidder=NULL,bidder_name=NULL,ver=?,changed=? WHERE "
                    + "id=?"),
            seq, db.clock.millis(), lot.id());
    }

    CompletableFuture<Void> price(User actor, Lot shown, long price) {
        return db.write((tx, seq) -> {
            db.trading();
            Lot lot = active(tx, shown);
            require(lot.mine(actor) && lot.bidder() == null, "只可调整自己尚无人出价的商品。");
            db.rules.checkPrice(price);
            tx.update("UPDATE " + db.lots + " SET price=?,ver=?,changed=? WHERE id=?", price, seq, db.clock.millis(),
                lot.id());
            return null;
        });
    }

    CompletableFuture<Void> cancel(User actor, Lot shown, boolean moderator) {
        return db
            .write((tx, seq) -> {
                Lot lot = active(tx, shown);
                require(moderator || (lot.mine(actor) && lot.bidder() == null), "已有人出价的拍卖不能自行撤回。");
                returned(tx, seq, lot);
                return lot.bidder() != null;
            })
            .thenAccept(refund -> {
                if (refund) payments.dispatch();
            });
    }

    CompletableFuture<Integer> expire() {
        long now = db.clock.millis();
        return db.sql
            .query("SELECT id FROM " + db.lots + " WHERE phase='OPEN' AND ends<=? ORDER BY ends LIMIT 32",
                r -> r.getLong(1), now)
            .thenCompose(ids -> {
                if (ids.isEmpty()) return CompletableFuture.completedFuture(0);
                return db.write((tx, seq) -> {
                    int expired = 0;
                    for (long id : ids) {
                        Lot lot = Catalog.byId(db, tx, id);
                        if (lot.state() != State.OPEN || lot.ends() > now) continue;
                        if (lot.bidder() != null)
                            sold(db, payments, tx, seq, lot, lot.bidder());
                        else
                            returned(tx, seq, lot);
                        expired++;
                    }
                    return expired;
                });
            });
    }

    CompletableFuture<ItemMove> reserve(User user, Lot shown) {
        return db.write((tx, seq) -> {
            require(tx.update("UPDATE " + db.lots + " SET phase='HANDOFF',ver=?,session_id=?,changed=?"
                            + " WHERE id=? AND recipient=? AND phase='READY' AND ver=?",
                        seq, db.run, db.clock.millis(), shown.id(), user.key(), shown.version())
                    == 1,
                "这份物品已被领取或正在交接。");
            byte[] bytes = tx.queryOne("SELECT payload FROM " + db.lots + " WHERE id=?", r -> r.getBytes(1), shown.id())
                               .orElseThrow();
            return new ItemMove(shown.id(), seq, bytes);
        });
    }

    CompletableFuture<Void> delivered(ItemMove move, boolean taken) {
        return db.write((tx, seq) -> {
            finishDelivery(tx, seq, move.id(), move.token(), taken);
            return null;
        });
    }

    private void finishDelivery(SqlSession tx, long seq, long id, long token, boolean taken) throws SQLException {
        String changes = taken ? "phase='TAKEN',payload=NULL" : "phase='READY'";
        require(tx.update("UPDATE " + db.lots + " SET " + changes + ",ver=?,session_id=NULL,changed=?"
                        + " WHERE id=? AND phase='HANDOFF' AND ver=?",
                    seq, db.clock.millis(), id, token)
                == 1,
            "交接记录已变化。");
    }

    // 强制关机可能打断实体背包和 SQL 两次独立保存。跨启动的不确定交接只能在核对后人工处理。
    CompletableFuture<List<String>> uncertain() {
        return db.sql.query("SELECT id,ver,phase,seller,recipient,title,qty FROM " + db.lots
                + " WHERE phase IN ('STAGING','HANDOFF') AND session_id<>? ORDER BY id LIMIT 10",
            r -> "#" + r.getLong("id") + " 核对码 " + r.getLong("ver") + " "
                + (r.getString("phase").equals("STAGING") ? "上架 " + r.getString("seller")
                                                          : "领取 " + r.getString("recipient"))
                + " " + r.getString("title") + " ×" + r.getInt("qty"),
            db.run);
    }

    CompletableFuture<Void> reconcile(long id, long version, boolean moved) {
        return db.write((tx, seq) -> {
            String session = tx.queryOne("SELECT session_id FROM " + db.lots
                                       + " WHERE id=? AND ver=? AND phase IN ('STAGING','HANDOFF') AND session_id<>?",
                                   r -> r.getString(1), id, version, db.run)
                                 .orElseThrow(() -> new MarketException("请先核对上一次启动遗留的记录。"));
            if (Catalog.byId(db, tx, id).state() == State.STAGING)
                finishStage(tx, id, seq, moved, session);
            else
                finishDelivery(tx, seq, id, version, moved);
            return null;
        });
    }
}
