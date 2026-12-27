package cn.hotcoco.market;

import java.util.List;
import java.util.UUID;

/** 与玩家实体分离的交易快照，可安全传入异步数据库任务。 */
final class Model {
    private Model() {}

    record User(UUID id, String name) {
        String key() { return id.toString(); }
    }
    record Profile(String bio, boolean invitations, boolean alerts) {}
    record Shop(String id, User owner, String title, String bio, String icon, long version) {
        boolean ownedBy(User user) { return owner.id().equals(user.id()); }
    }
    record Partner(User player, boolean invited, long token) {}
    record Invite(String shop, String title, String owner, long expires, long token) {}
    record Team(Shop shop, List<Partner> people) {}
    record AccountView(Profile profile, Shop shop, int selling, int waiting, int invitations, int bought, int sold,
        long spent, long income) {}

    enum Category {
        BLOCK("建筑方块"),
        GEAR("装备工具"),
        FOOD("食物农产"),
        MINERAL("矿物材料"),
        MAGIC("附魔药水"),
        REDSTONE("红石机关"),
        TRAVEL("交通运输"),
        STORAGE("收纳容器"),
        OTHER("其他物品");
        final String title;
        Category(String title) { this.title = title; }
    }
    record Card(String title, String keywords, Category category, byte[] preview) {}
    record Goods(String material, String title, String keywords, Category category, int quantity, byte[] data, byte[] preview) {
        Goods(String material, String title, String keywords, Category category, int quantity, byte[] data) {
            this(material, title, keywords, category, quantity, data, null);
        }
        Card card() { return new Card(title, keywords, category, preview); }
    }
    record Draft(User seller, String shopId, Goods goods, long price, int auctionMinutes, int rate, Rules rules) {
        boolean auction() { return auctionMinutes > 0; }
    }

    enum State { STAGING, OPEN, CHARGING, READY, HANDOFF, TAKEN }
    record Lot(long id, long version, State state, User seller, String shopId, String shopName, String material,
        String title, Category category, int quantity, boolean auction, long price, int rate, long step, User bidder,
        long ends, String recipient, long soldAt) {
        boolean mine(User player) { return player.id().equals(seller.id()); }
        String merchant() { return seller.name(); }
        long fee() { return Rules.Tax.fee(price, rate); }
        long nextBid() {
            if (bidder == null) return price;
            MarketException.require(price <= Long.MAX_VALUE - step, "已达到最高出价。");
            return price + step;
        }
    }
    record ItemMove(long id, long token, byte[] data) {}
    record Alert(User player, String text) {}

    enum Kind { BUY, BID, CREATE, RENAME, PAYOUT, REFUND }
    record Payment(UUID id, Kind kind, String target, User player, long amount) {
        boolean credit() { return kind == Kind.PAYOUT || kind == Kind.REFUND; }
    }
    record Status(int live, int waiting, int charging, int blocked, int uncertain, int rate) {}
    record Window<T>(List<T> items, int total, int start) {
        static final int SIZE = 112;
        static int clamp(int start, int total) {
            return Math.clamp(start / SIZE, 0, Math.max(0, total - 1) / SIZE) * SIZE;
        }
    }
}
