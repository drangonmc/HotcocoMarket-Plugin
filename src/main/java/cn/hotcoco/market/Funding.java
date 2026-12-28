package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.Model.*;
import static cn.hotcoco.market.MarketException.require;

/** 先锁定交易版本并记下待扣金额。重启后钱包仍用原 UUID，回执只会生效一次。 */
final class Funding {
    private final MarketDb db;
    private final Payments payments;

    Funding(MarketDb db, Payments payments) {
        this.db = db;
        this.payments = payments;
    }

    static void capacity(MarketDb db, SqlSession tx, User user) throws SQLException {
        require(MarketDb.count(tx, db.lots + " WHERE seller=? AND phase IN ('OPEN','STAGING','CHARGING','SUPPLYING')",
            user.key()) < db.rules.maxListings(), "在售数量已达上限。");
    }

    void prepare(SqlSession tx, long seq, Draft draft, boolean demand) throws SQLException {
        db.trading();
        Rules rules = db.rules;
        Goods goods = draft.goods();
        require(rules.equals(draft.rules()) && draft.rate() == db.rate(tx), "规则或税率已变化，请重新确认上架。");
        rules.checkPrice(draft.price());
        require(!rules.denied().contains(goods.material()), "本服禁止寄售该物品。");
        require(goods.data().length > 0 && goods.data().length <= rules.maxBytes() && goods.quantity() > 0,
            "物品数据或数量超出限制。");
        require(draft.auctionMinutes() == 0 || (!demand && rules.auctions() && draft.auctionMinutes() == rules.minutes()),
            "拍卖时长由服务器固定，请刷新。");
        require(draft.shopId() == null, "请使用个人交易。");
        capacity(db, tx, draft.seller());
        long now = db.clock.millis();
        long duration = rules.lifetime(draft.auction());
        tx.update("INSERT INTO " + db.lots + """
                 (id,ver,phase,seller,seller_name,material,title,keywords,category,qty,payload,
                 auction,price,rate,increment_by,ends,session_id,changed)
                 VALUES (?,?,'STAGING',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, seq, seq, draft.seller().key(), draft.seller().name(), goods.material(), goods.title(),
            goods.keywords(), goods.category().name(), goods.quantity(), goods.data(), draft.auction() ? 1 : 0,
            draft.price(), draft.rate(), rules.step(), now + duration, db.run, now);
        tx.update("INSERT INTO " + db.offers + " (id,demand,listed,duration_ms,listing_fee,next_rate) VALUES (?,?,?,?,?,?)",
            seq, demand ? 1 : 0, seq, duration, rules.publishFee(), draft.rate());
        ItemIndex.insert(db, tx, seq, goods.card());
    }

    CompletableFuture<Void> request(Draft draft) {
        return db.write((tx, seq) -> {
            prepare(tx, seq, draft, true);
            return lock(tx, seq, seq, Kind.REQUEST, draft.seller(), draft.rules().charge(draft.price(), true));
        }).thenCompose(payments::submit);
    }

    Payment stageResult(SqlSession tx, long id, long seq, boolean moved, String session) throws SQLException {
        int changed = tx.update("UPDATE " + db.lots + " SET ver=?,session_id=NULL WHERE id=? AND phase='STAGING' AND session_id=?",
            seq, id, session);
        require(changed == 1, "这次上架已处理。");
        if (!moved) {
            tx.update("DELETE FROM " + db.cards + " WHERE id=?", id);
            tx.update("DELETE FROM " + db.offers + " WHERE id=?", id);
            tx.update("DELETE FROM " + db.lots + " WHERE id=?", id);
            return null;
        }
        var fee = tx.queryOne("SELECT listing_fee FROM " + db.offers + " WHERE id=?", r -> r.getLong(1), id);
        if (fee.isEmpty()) {
            // 只恢复旧版已扣物、尚待管理员核对的交接，不对历史订单追收新费用。
            tx.update("UPDATE " + db.lots + " SET phase='OPEN' WHERE id=?", id);
            return null;
        }
        require(fee.get() > 0, "上架费配置异常。");
        return lock(tx, seq, id, Kind.LIST, Catalog.byId(db, tx, id).seller(), fee.get());
    }

    private Payment lock(SqlSession tx, long seq, long id, Kind kind, User user, long amount) throws SQLException {
        Payment payment = payments.queue(tx, kind, Long.toString(id), user, amount);
        tx.update("UPDATE " + db.lots + " SET phase='CHARGING',ver=?,charge=?,changed=? WHERE id=?",
            seq, payment.id().toString(), db.clock.millis(), id);
        return payment;
    }

    static void ensureTerms(MarketDb db, SqlSession tx, long id) throws SQLException {
        if (MarketDb.count(tx, db.offers + " WHERE id=?", id) == 0)
            tx.update("INSERT INTO " + db.offers + " (id,listed) VALUES (?,?)", id, id);
    }

    CompletableFuture<Void> renew(User actor, Lot shown, Rules quote, int rate) {
        return db.write((tx, seq) -> {
            db.trading();
            var lot = Catalog.byId(db, tx, shown.id());
            var rules = db.rules;
            require(quote.equals(rules) && lot.version() == shown.version() && lot.mine(actor)
                && lot.bidder() == null && (lot.returned() || lot.state() == State.OPEN && lot.ends() > db.clock.millis()),
                "商品、规则或出价已变化，请刷新。");
            boolean relist = lot.returned();
            require(!lot.auction() || rules.auctions(), "当前已暂停新拍卖和拍卖重置。");
            if (relist) {
                capacity(db, tx, actor);
                require(!rules.denied().contains(lot.material()) && (!lot.auction() || rules.auctions()), "已暂停此类新上架。");
                rules.checkPrice(lot.price());
                require(rate == db.rate(tx), "税率已变化，请刷新后核对。");
            }
            ensureTerms(db, tx, lot.id());
            tx.update("UPDATE " + db.offers + " SET duration_ms=?,next_rate=?,proposed=? WHERE id=?",
                rules.lifetime(lot.auction()), relist ? rate : lot.rate(), relist ? rules.step() : lot.step(), lot.id());
            return lock(tx, seq, lot.id(), relist ? Kind.RELIST : Kind.RENEW, actor,
                relist ? rules.charge(lot.price(), lot.demand()) : rules.renewFee());
        }).thenCompose(payments::submit);
    }

    Payment changePrice(SqlSession tx, long seq, Lot lot, long price) throws SQLException {
        db.rules.checkPrice(price);
        require(lot.bidder() == null && price != lot.price(), "已有出价或价格未变化。");
        if (lot.demand() && price > lot.price()) {
            tx.update("UPDATE " + db.offers + " SET proposed=? WHERE id=?", price, lot.id());
            return lock(tx, seq, lot.id(), Kind.RAISE, lot.seller(), price - lot.price());
        }
        if (lot.demand()) payments.queue(tx, Kind.REFUND, Long.toString(lot.id()), lot.seller(), lot.price() - price);
        tx.update("UPDATE " + db.lots + " SET price=?,ver=?,changed=? WHERE id=?", price, seq, db.clock.millis(), lot.id());
        return null;
    }

    private record Terms(long duration, int rate, long proposed) {}

    static void finish(MarketDb db, SqlSession tx, long seq, Payment p, boolean success) throws SQLException {
        long id = Long.parseLong(p.target());
        var lot = Catalog.byId(db, tx, id);
        require(lot.state() == State.CHARGING && lot.mine(p.player()), "付款关联已经改变。");
        int n = tx.update("UPDATE " + db.lots + " SET ver=?,charge=NULL,changed=?,session_id=NULL WHERE id=? AND charge=?",
            seq, db.clock.millis(), id, p.id().toString());
        if (n != 1) throw new SQLException("订单收费关联异常 " + p.id());
        if (!success) {
            if (p.kind() == Kind.REQUEST) {
                // 样品从未离开买家，失败绝不能投递给买家。
                tx.update("DELETE FROM " + db.cards + " WHERE id=?", id);
                tx.update("DELETE FROM " + db.offers + " WHERE id=?", id);
                tx.update("DELETE FROM " + db.lots + " WHERE id=?", id);
            } else if (p.kind() == Kind.LIST || p.kind() == Kind.RELIST) {
                tx.update("UPDATE " + db.lots + " SET phase='READY',recipient=seller WHERE id=?", id);
            } else tx.update("UPDATE " + db.lots + " SET phase='OPEN' WHERE id=?", id);
            return;
        }
        Terms terms = tx.queryOne("SELECT duration_ms,next_rate,proposed FROM " + db.offers + " WHERE id=?",
            r -> new Terms(r.getLong(1), r.getInt(2), r.getLong(3)), id).orElseThrow();
        if (p.kind() == Kind.RAISE) {
            tx.update("UPDATE " + db.lots + " SET phase='OPEN',price=? WHERE id=?", terms.proposed(), id);
            return;
        }
        if (p.kind() != Kind.RENEW)
            tx.update("UPDATE " + db.offers + " SET listed=? WHERE id=?", seq, id);
        tx.update("UPDATE " + db.lots + " SET phase='OPEN',recipient=NULL,ends=?,rate=?,increment_by=? WHERE id=?",
            db.clock.millis() + terms.duration(), terms.rate(), p.kind() == Kind.RELIST ? terms.proposed() : lot.step(), id);
    }
}
