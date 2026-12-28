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
    final Funding funding;
    Listings(MarketDb db, Payments payments) {
        this.db = db;
        this.payments = payments;
        funding = new Funding(db, payments);
    }

    CompletableFuture<Long> stage(Draft draft) {
        return db.write((tx, seq) -> {
            funding.prepare(tx, seq, draft, false);
            return seq;
        });
    }

    CompletableFuture<Void> staged(long id, boolean taken) {
        return db.write((tx, seq) -> funding.stageResult(tx, id, seq, taken, db.run)).thenCompose(payments::submit);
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
                require(!lot.demand(), "请用对应的物品完成收购订单。");
                if (lot.auction()) {
                    require(lot.bidder() == null || !lot.bidder().id().equals(buyer.id()), "你已经是最高出价者。");
                    long now = db.clock.millis();
                    require(lot.ends() > now && amount >= lot.nextBid(now, db.rules),
                        "出价不足，当前最少加价 " + db.rules.money(lot.increment(now, db.rules)) + "，请刷新。");
                    Funding.ensureTerms(db, tx, lot.id());
                    tx.update("UPDATE " + db.offers + " SET last_minute=? WHERE id=?", lot.lastMinute(now) ? 1 : 0, lot.id());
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
            boolean late = tx.queryOne("SELECT last_minute FROM " + db.offers + " WHERE id=?",
                row -> row.getBoolean(1), lot.id()).orElse(false);
            long end = late ? db.clock.millis() + 60_000L : lot.ends();
            tx.update("UPDATE " + db.lots + " SET price=?,bidder=?,bidder_name=?,ends=? WHERE id=?", p.amount(),
                p.player().key(), p.player().name(), end, lot.id());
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
        if (lot.demand()) payments.queue(tx, Kind.REFUND, Long.toString(lot.id()), lot.seller(), lot.price());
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
            return funding.changePrice(tx, seq, lot, price);
        }).thenCompose(payments::submit).thenRun(() -> { if (shown.demand()) payments.dispatch(); });
    }

    CompletableFuture<Void> cancel(User actor, Lot shown, boolean moderator) {
        return db
            .write((tx, seq) -> {
                Lot lot = active(tx, shown);
                require(moderator || (lot.mine(actor) && lot.bidder() == null), "已有人出价的拍卖不能自行撤回。");
                returned(tx, seq, lot);
                return lot.bidder() != null || lot.demand();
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

    // 收购者的样品从未进过库存。只有供货人实际交出的那份物品可以变成 READY 可领原件。
    CompletableFuture<Long> reserveSupply(User supplier, Lot shown, byte[] goods) {
        return db.write((tx, seq) -> {
            db.trading();
            Lot lot = active(tx, shown);
            require(lot.demand() && !lot.mine(supplier), "不能向自己的收购单供货。");
            require(goods.length > 0 && goods.length <= db.rules.maxBytes(), "供货物品数据超出限制。");
            require(tx.update("UPDATE " + db.offers + " SET supplier=?,supplier_name=?,supply=? WHERE id=? AND demand=1",
                supplier.key(), supplier.name(), goods, lot.id()) == 1, "收购记录已失效。");
            tx.update("UPDATE " + db.lots + " SET phase='SUPPLYING',ver=?,session_id=?,changed=? WHERE id=?",
                seq, db.run, db.clock.millis(), lot.id());
            return seq;
        });
    }

    CompletableFuture<Void> supplied(long id, long token, boolean moved) {
        return db.write((tx, seq) -> {
            Lot current = Catalog.byId(db, tx, id);
            require(current.state() == State.SUPPLYING && current.version() == token, "请勿重复提交供货。");
            finishSupply(tx, seq, current, moved);
            return moved;
        }).thenAccept(ok -> { if (ok) payments.dispatch(); });
    }

    private void finishSupply(SqlSession tx, long seq, Lot lot, boolean moved) throws SQLException {
        if (moved) {
            record Supply(User supplier, byte[] bytes) {}
            var supply = tx.queryOne("SELECT supplier,supplier_name,supply FROM " + db.offers + " WHERE id=? AND demand=1",
                r -> new Supply(new User(java.util.UUID.fromString(r.getString(1)), r.getString(2)), r.getBytes(3)),
                lot.id()).orElseThrow();
            long now = db.clock.millis();
            // 成交后恢复统一账单语义。seller 是供货人，bidder/recipient 是收购人。
            tx.update("UPDATE " + db.lots + " SET phase='READY',recipient=?,bidder=?,bidder_name=?,seller=?,seller_name=?,"
                + "payload=?,sold_at=?,fee=?,ver=?,changed=?,session_id=NULL WHERE id=?",
                lot.seller().key(), lot.seller().key(), lot.seller().name(), supply.supplier().key(),
                supply.supplier().name(), supply.bytes(), now, lot.fee(), seq, now, lot.id());
            payments.queue(tx, Kind.PAYOUT, Long.toString(lot.id()), supply.supplier(), lot.price() - lot.fee());
        } else {
            tx.update("UPDATE " + db.lots + " SET phase='OPEN',ver=?,session_id=NULL WHERE id=?", seq, lot.id());
        }
        tx.update("UPDATE " + db.offers + " SET supplier=NULL,supplier_name=NULL,supply=NULL WHERE id=?", lot.id());
    }

    CompletableFuture<Void> dismiss(User actor, Lot lot) {
        return db.write((tx, seq) -> {
            var live = Catalog.byId(db, tx, lot.id());
            require(live.unfilled() && live.returned() && live.mine(actor) && live.version() == lot.version(),
                "该收购记录已变化。");
            tx.update("UPDATE " + db.lots + " SET phase='TAKEN',payload=NULL,ver=? WHERE id=?", seq, lot.id());
            return null;
        });
    }

    CompletableFuture<ItemMove> reserve(User user, Lot shown) {
        return db.write((tx, seq) -> {
            require(!Catalog.byId(db, tx, shown.id()).unfilled(), "收购样品不能领取，托管款已安排退回。");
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
        return db.sql.query("SELECT l.id,ver,phase,seller,recipient,title,qty,o.supplier FROM " + db.lots + " l LEFT JOIN " + db.offers + " o ON l.id=o.id"
                + " WHERE phase IN ('STAGING','HANDOFF','SUPPLYING') AND session_id<>? ORDER BY l.id LIMIT 10",
            r -> "#" + r.getLong("id") + " 核对码 " + r.getLong("ver") + " "
                + (r.getString("phase").equals("STAGING") ? "上架 " + r.getString("seller")
                                                          : r.getString("phase").equals("SUPPLYING") ? "供货 " + r.getString("supplier") : "领取 " + r.getString("recipient"))
                + " " + r.getString("title") + " ×" + r.getInt("qty"),
            db.run);
    }

    CompletableFuture<Void> reconcile(long id, long version, boolean moved) {
        return db.write((tx, seq) -> {
            String session = tx.queryOne("SELECT session_id FROM " + db.lots
                                       + " WHERE id=? AND ver=? AND phase IN ('STAGING','HANDOFF','SUPPLYING') AND session_id<>?",
                                   r -> r.getString(1), id, version, db.run)
                                 .orElseThrow(() -> new MarketException("请先核对上一次启动遗留的记录。"));
            Lot lot = Catalog.byId(db, tx, id);
            if (lot.state() == State.STAGING) return funding.stageResult(tx, id, seq, moved, session);
            if (lot.state() == State.SUPPLYING) finishSupply(tx, seq, lot, moved);
            else finishDelivery(tx, seq, id, version, moved);
            return (Payment) null;
        }).thenCompose(payments::submit).thenRun(payments::dispatch);
    }
}
