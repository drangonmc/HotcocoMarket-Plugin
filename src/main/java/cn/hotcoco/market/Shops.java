package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.MarketDb.count;
import static cn.hotcoco.market.MarketException.*;
import static cn.hotcoco.market.Model.*;

/** 店铺只组织货架和成员。物品所有权、拍卖与收款始终跟随实际上架人。 */
final class Shops {
    private final MarketDb db;
    private final Payments payments;
    static final List<String> ICONS = List.of("BARREL", "CHEST", "BEEHIVE", "BOOKSHELF", "DIAMOND", "CAKE", "ANVIL",
        "ENCHANTING_TABLE", "PINK_TULIP", "LANTERN", "OAK_SAPLING", "BREWING_STAND");

    Shops(MarketDb db, Payments payments) {
        this.db = db;
        this.payments = payments;
    }

    static Shop read(ResultSet r) throws SQLException {
        return new Shop(r.getString("id"),
            new User(UUID.fromString(r.getString("owner_id")), r.getString("owner_name")), r.getString("title"),
            r.getString("bio"), r.getString("icon"), r.getLong("ver"));
    }

    static Profile profile(MarketDb db, SqlSession tx, User user) throws SQLException {
        return tx
            .queryOne("SELECT * FROM " + db.profiles + " WHERE player=?",
                r -> new Profile(r.getString("bio"), r.getBoolean("invites"), r.getBoolean("alerts")), user.key())
            .orElse(new Profile("", true, true));
    }

    CompletableFuture<Void> updateProfile(User player, Profile before, Profile next) {
        return db.write((tx, seq) -> {
            require(profile(db, tx, player).equals(before), "资料已更新，请重新打开。");
            String bio = clean(next.bio(), 48, true);
            tx.update("DELETE FROM " + db.profiles + " WHERE player=?", player.key());
            tx.update("INSERT INTO " + db.profiles + " (player,bio,invites,alerts) VALUES (?,?,?,?)", player.key(), bio,
                next.invitations() ? 1 : 0, next.alerts() ? 1 : 0);
            return null;
        });
    }

    static Shop mine(MarketDb db, SqlSession tx, User user) throws SQLException {
        return tx
            .queryOne("SELECT s.* FROM " + db.shops + " s JOIN " + db.people
                    + " m ON s.id=m.shop WHERE m.player=? AND s.ready=1",
                Shops::read, user.key())
            .orElse(null);
    }

    private void unbound(SqlSession tx, User player) throws SQLException {
        require(count(tx, db.people + " WHERE player=?", player.key()) == 0, "这位玩家已有商铺，或正在开店。");
    }

    private void owner(SqlSession tx, User player, Shop shop) throws SQLException {
        require(count(tx, db.shops + " WHERE id=? AND owner_id=? AND ready=1 AND ver=? AND charge IS NULL", shop.id(),
                    player.key(), shop.version())
                == 1,
            "请店主在店铺操作完成后重新打开管理页。");
    }

    CompletableFuture<Void> name(User user, Shop existing, String title, String bio, Rules quote) {
        return db
            .write((tx, seq) -> {
                db.trading();
                require(quote.equals(db.rules), "费用或规则已更新，请重新确认。");
                String name = clean(title, 16, false);
                String key = fold(name);
                boolean opening = existing == null;
                if (opening)
                    unbound(tx, user);
                else
                    owner(tx, user, existing);
                require(count(tx, db.shops + " WHERE title_key=? OR rename_key=?", key, key) == 0,
                    "这个店名已被使用或正在申请。");
                String id = opening ? UUID.randomUUID().toString() : existing.id();
                long fee = opening ? quote.createFee() : quote.renameFee();
                Payment charge =
                    fee == 0 ? null : payments.queue(tx, opening ? Kind.CREATE : Kind.RENAME, id, user, fee);
                String payment = charge == null ? null : charge.id().toString();
                if (opening) {
                    tx.update("INSERT INTO " + db.shops
                            + (" (id,owner_id,owner_name,title,title_key,bio,icon,ready,ver,charge) VALUES "
                                + "(?,?,?,?,?,?,?,?,?,?)"),
                        id, user.key(), user.name(), name, key, clean(bio, 48, true), ICONS.getFirst(),
                        fee == 0 ? 1 : 0, seq, payment);
                    join(tx, id, user, seq);
                    if (charge == null) tx.update("DELETE FROM " + db.invites + " WHERE player=?", user.key());
                } else if (charge == null) {
                    tx.update("UPDATE " + db.shops + " SET title=?,title_key=?,ver=? WHERE id=?", name, key, seq, id);
                } else {
                    tx.update("UPDATE " + db.shops + " SET rename_to=?,rename_key=?,charge=?,ver=? WHERE id=?", name,
                        key, payment, seq, id);
                }
                return charge;
            })
            .thenCompose(payments::submit);
    }

    static void finish(MarketDb db, SqlSession tx, long seq, Payment p, boolean success) throws SQLException {
        int changes;
        if (p.kind() == Kind.CREATE && !success) {
            changes = tx.update("DELETE FROM " + db.shops + " WHERE id=? AND charge=?", p.target(), p.id().toString());
            tx.update("DELETE FROM " + db.people + " WHERE shop=?", p.target());
        } else {
            String rename = success && p.kind() == Kind.RENAME ? "title=rename_to,title_key=rename_key," : "";
            changes = tx.update("UPDATE " + db.shops + " SET " + rename
                    + "ready=1,rename_to=NULL,rename_key=NULL,charge=NULL,ver=? WHERE id=? AND charge=?",
                seq, p.target(), p.id().toString());
            if (p.kind() == Kind.CREATE) tx.update("DELETE FROM " + db.invites + " WHERE player=?", p.player().key());
        }
        if (changes != 1) throw new SQLException("店铺付款关联异常 " + p.id());
    }

    CompletableFuture<Void> decorate(User player, Shop shop, String bio, String icon) {
        return db.write((tx, seq) -> {
            owner(tx, player, shop);
            require(ICONS.contains(icon), "请选择可用招牌。");
            tx.update("UPDATE " + db.shops + " SET icon=?,bio=?,ver=? WHERE id=?", icon, clean(bio, 48, true), seq,
                shop.id());
            return null;
        });
    }

    private void join(SqlSession tx, String shop, User player, long token) throws SQLException {
        tx.update("INSERT INTO " + db.people + " (player,username,shop,token) VALUES (?,?,?,?)", player.key(),
            player.name(), shop, token);
    }

    private int partners(SqlSession tx, String shop) throws SQLException {
        return count(tx, db.people + " WHERE shop=?", shop) - 1;
    }

    CompletableFuture<Team> team(User player) {
        return db.sql.transaction(tx -> {
            Shop shop = mine(db, tx, player);
            if (shop == null) return new Team(null, List.of());
            var people = new ArrayList<>(tx.query(
                "SELECT * FROM " + db.people + " WHERE shop=? ORDER BY token", r -> member(r, false), shop.id()));
            if (shop.ownedBy(player))
                people.addAll(tx.query("SELECT * FROM " + db.invites + " WHERE shop=? AND expires>? ORDER BY token",
                    r -> member(r, true), shop.id(), db.clock.millis()));
            return new Team(shop, List.copyOf(people));
        });
    }

    private static Partner member(ResultSet r, boolean invited) throws SQLException {
        return new Partner(
            new User(UUID.fromString(r.getString("player")), r.getString("username")), invited, r.getLong("token"));
    }

    CompletableFuture<Void> invite(User owner, Shop shop, User target) {
        return db.write((tx, seq) -> {
            owner(tx, owner, shop);
            unbound(tx, target);
            require(profile(db, tx, target).invitations(), "对方已关闭合作邀请。");
            long now = db.clock.millis();
            tx.update("DELETE FROM " + db.invites + " WHERE (shop=? OR player=?) AND expires<=?", shop.id(),
                target.key(), now);
            require(count(tx, db.invites + " WHERE player=? AND shop=?", target.key(), shop.id()) == 0, "邀请已发出。");
            int reserved = count(tx, db.invites + " WHERE shop=?", shop.id());
            require(partners(tx, shop.id()) + reserved < db.rules.partners(), "名额已满，待接受的邀请也占一席。");
            require(count(tx, db.invites + " WHERE player=?", target.key()) < 28, "对方待处理的邀请过多。");
            tx.update("INSERT INTO " + db.invites + " (player,username,shop,expires,token) VALUES (?,?,?,?,?)",
                target.key(), target.name(), shop.id(), now + db.rules.inviteHours() * 3600000L, seq);
            return null;
        });
    }

    CompletableFuture<List<Invite>> invitations(User player) {
        return db.sql.query("SELECT i.*,s.title,s.owner_name FROM " + db.invites + " i JOIN " + db.shops
                + " s ON i.shop=s.id WHERE i.player=? AND i.expires>? ORDER BY i.expires LIMIT 28",
            r -> new Invite(r.getString("shop"), r.getString("title"), r.getString("owner_name"), r.getLong("expires"),
                r.getLong("token")),
            player.key(), db.clock.millis());
    }

    CompletableFuture<Void> respond(User player, Invite invite, boolean accept) {
        return db.write((tx, seq) -> {
            require(tx.update("DELETE FROM " + db.invites + " WHERE shop=? AND player=? AND token=? AND expires>?",
                        invite.shop(), player.key(), invite.token(), db.clock.millis())
                    == 1,
                "邀请已过期或被撤回。");
            if (accept) {
                unbound(tx, player);
                require(count(tx, db.shops + " WHERE id=? AND ready=1 AND title=?", invite.shop(), invite.title()) == 1,
                    "店铺已发生变化，请刷新。");
                require(partners(tx, invite.shop()) < db.rules.partners(), "店铺名额已满。");
                join(tx, invite.shop(), player, seq);
                tx.update("DELETE FROM " + db.invites + " WHERE player=?", player.key());
            }
            return null;
        });
    }

    CompletableFuture<Void> remove(User actor, Shop shop, Partner target) {
        return db.write((tx, seq) -> {
            if (!actor.id().equals(target.player().id()) || target.invited()) owner(tx, actor, shop);
            require(!shop.ownedBy(target.player()), "店主不能退出，请使用关闭店铺。");
            String table = target.invited() ? db.invites : db.people;
            require(tx.update("DELETE FROM " + table + " WHERE shop=? AND player=? AND token=?", shop.id(),
                        target.player().key(), target.token())
                    == 1,
                "成员状态已变化。");
            if (!target.invited()) detach(tx, seq, shop.id(), target.player().key());
            return null;
        });
    }

    private void detach(SqlSession tx, long seq, String shop, String player) throws SQLException {
        tx.update(
            "UPDATE " + db.lots + " SET shop=NULL,ver=? WHERE shop=? AND seller=? AND phase IN ('OPEN','CHARGING')",
            seq, shop, player);
    }

    CompletableFuture<Void> close(User player, Shop shop) {
        return db.write((tx, seq) -> {
            owner(tx, player, shop);
            for (var member :
                tx.query("SELECT player FROM " + db.people + " WHERE shop=?", r -> r.getString(1), shop.id()))
                detach(tx, seq, shop.id(), member);
            tx.update("DELETE FROM " + db.invites + " WHERE shop=?", shop.id());
            tx.update("DELETE FROM " + db.people + " WHERE shop=?", shop.id());
            tx.update("DELETE FROM " + db.shops + " WHERE id=?", shop.id());
            return null;
        });
    }
}
