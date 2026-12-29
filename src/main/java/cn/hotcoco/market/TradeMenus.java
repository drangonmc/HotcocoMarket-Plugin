package cn.hotcoco.market;

import static cn.hotcoco.market.MarketStyle.Role.*;
import cn.hotcoco.api.ui.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class TradeMenus extends Menu {
    enum Origin { PUBLIC, SHOP, SELF }

    TradeMenus(Market app) { super(app); }

    void sell(Player p) { app.editor.start(p); }

    static String headHint(Origin origin, String name) {
        return switch (origin) {
            case SELF -> "这是你自己的商铺";
            case SHOP -> "你已经在这家店铺里了";
            case PUBLIC -> "进入 " + name + " 的店铺";
        };
    }

    void detail(Player p, Lot lot, Consumer<Player> back, Origin origin) {
        var source = app.windows.origin(p);
        app.catalog.detail(lot).whenComplete((data, error) -> app.plugin.later(p, () -> {
            if (!source.getAsBoolean() || !can(p, "use")) return;
            if (error != null) {
                app.plugin.problem(p, error);
                back.accept(p);
            } else safe(p, () -> display(p, data, back, lot.mine(user(p)) ? Origin.SELF : origin));
        }));
    }

    private void display(Player p, Detail detail, Consumer<Player> back, Origin origin) {
        var lot = detail.lot();
        var original = ItemStack.deserializeBytes(detail.data());
        boolean own = origin == Origin.SELF;
        var title = ChestTitle.of("▣", own ? "管理商品" : "商品详情", titleGold(lot.price()));
        var menu = ChestMenu.child(app.skin.title(p, title, 5), back, this::home).rows(5)
            .guide(GuideBook.builder(own ? "管理说明" : "交易说明", lot.mode().title,
                own ? "下方可改价、付费延期或下架" : "核对物品、数量和价格后点击下方按钮")
                .field("编号", "#" + lot.id()).warning(lot.demand() ? "供货时主手物品须与样品完全一致"
                    : lot.auction() ? "出价后托管金额，被超过时全额退回" : "购买整份，成交后在领取箱取货").build());

        var owner = head(lot.seller(), lot.seller().name()).description(
            detail.profile().bio().isBlank() ? "个人交易店铺" : detail.profile().bio());
        String hint = headHint(origin, lot.seller().name());
        Consumer<Player> here = who -> detail(who, lot, back, origin);
        if (origin == Origin.PUBLIC) owner.left(hint, who -> app.browse.seller(who, lot.seller(), here));
        else owner.description(hint);
        menu.button(11, owner.build());
        menu.button(13, physical(lot, original).field("分类", lot.category().title).build());

        var price = PRICE.icon(GOLD_INGOT, "价格与交易明细")
            .field("方式", lot.mode().title).field("整份总价", gold(lot.price()))
            .field("剩余", BrowseMenus.remaining(lot.ends() - app.db.clock.millis())).field("锁定税率", Rules.Tax.percent(lot.rate()));
        if (lot.auction()) price.field("领先者", lot.bidder() == null ? "暂无" : lot.bidder().name());
        if (lot.demand() || own) price.field(lot.demand() ? "供货人税后所得" : "税后入账", gold(lot.price()-lot.fee()));
        menu.button(15, price.build());

        if (own) {
            boolean editable = lot.bidder() == null && can(p, "sell");
            String reason = lot.bidder() != null ? "已有出价，不能改动拍卖" : "无寄售权限";
            var adjust = PRICE.icon(GOLD_INGOT, "调整总价").field("当前总价", gold(lot.price()));
            menu.button(29, editable ? adjust.left("输入新总价", who -> changePrice(who, lot, original, here, back)).build()
                : adjust.locked(reason));
            var extension = PRICE.icon(glow(CLOCK, lot.ends()-app.db.clock.millis() < MarketStyle.NEAR_END), "付费延期")
                .field("费用", gold(rules().renewFee())).field("重置为", duration(lot, rules()));
            menu.button(31, editable ? extension.left("核对延期费用", who -> renew(who, lot, here)).build()
                : extension.locked(reason));
            var remove = RISK.icon(RED_DYE, "下架退回");
            menu.button(33, lot.bidder() == null ? remove.left("核对下架", who -> cancel(who, lot, original, false, back)).build()
                : remove.locked(reason));
        } else {
            String action = lot.demand() ? "确认出售" : lot.auction() ? "进入拍卖出价" : "确认购买";
            var trade = (lot.auction() ? PRICE : ACTION).icon(glow(EMERALD, true), action).field("整份总价", gold(lot.price()));
            menu.button(31, can(p, lot.demand() ? "sell" : "buy") ? trade.left(action, who -> {
                if (lot.auction()) app.auction.show(who, lot, original, here);
                else if (lot.demand()) supply(who, lot, original, here);
                else purchase(who, lot, original, lot.price(), here);
            }).build() : trade.locked("没有相应交易权限"));
        }
        if (can(p, "admin")) menu.button(44, RISK.icon(BARRIER, "管理下架")
            .description("原物或托管本金退回原主，已有出价全额退回")
            .left("核对管理下架", who -> cancel(who, lot, original, true, back)).build());
        open(p, menu);
    }

    private UiButton.Builder physical(Lot lot, ItemStack original) {
        return ItemPresentation.fromOriginal(original, rules(), "#" + lot.id(), lot.title(), lot.quantity())
            .field(lot.demand() ? "收购人" : "卖家", lot.seller().name());
    }

    void purchase(Player p, Lot lot, ItemStack item, long amount, Consumer<Player> back) {
        boolean auction = lot.auction();
        var subject = physical(lot, item).field("立即扣款", gold(amount))
            .description(auction ? "被超过时自动全额退款，到期最高者得标" : "整份放入领取箱，成交后不能撤销").build();
        confirm(p, auction ? "确认出价" : "确认购买", subject, "buy", back,
            who -> done(who, app.listings.purchase(user(who), lot, amount),
                auction ? "出价成功，已托管出价。" : "购买成功，物品已放入领取箱。",
                x -> app.browse.show(x, Query.of(auction ? View.BIDS : View.PICKUP))), titleGold(amount));
    }

    private void supply(Player p, Lot lot, ItemStack sample, Consumer<Player> back) {
        var hand = p.getInventory().getItemInMainHand();
        if (!hand.isSimilar(sample) || hand.getAmount() < lot.quantity()) {
            UiText.send(p, "市场", UiTone.WARNING, "请在主手拿好与样品属性一致的 " + lot.title() + " ×" + lot.quantity());
            return;
        }
        var subject = physical(lot, sample).field("税后入账", gold(lot.price() - lot.fee()))
            .description("从你的主手交付整份物品，收购款由市场结算").build();
        confirm(p, "确认出售", subject, "sell", back, who -> done(who, app.inventory.supply(who, lot, sample),
            "供货成功，卖款已安排入账。", x -> app.browse.show(x, Query.of(View.SOLD))), titleGold(lot.price()-lot.fee()));
    }

    private void changePrice(Player p, Lot lot, ItemStack item, Consumer<Player> here, Consumer<Player> back) {
        app.editor.amount(p, "设置新总价", lot.price(), here, (who, price) -> {
            require(price != lot.price(), "新总价与原价相同。");
            var subject = physical(lot, item).field("旧总价", gold(lot.price())).field("新总价", gold(price));
            if (lot.demand()) subject.field(price > lot.price() ? "需补托管" : "退回差价", gold(Math.abs(price - lot.price())));
            else subject.field("预计税后收入", gold(price - Rules.Tax.fee(price, lot.rate())));
            confirm(who, "确认改价", subject.build(), "sell", here,
                x -> done(x, app.listings.price(user(x), lot, price), "价格已更新。", back), titleGold(price));
        });
    }

    private String duration(Lot lot, Rules r) {
        return (lot.auction() ? r.minutes() / 60 : r.hours()) + " 小时";
    }

    void renew(Player p, Lot lot, Consumer<Player> back) {
        if (!can(p, "sell") || !lot.mine(user(p))) return;
        await(p, app.catalog.quote(user(p)), quote -> {
            boolean relist = lot.returned();
            var r = quote.rules();
            long cost = relist ? r.charge(lot.price(), lot.demand()) : r.renewFee();
            var subject = AUCTION.icon(CLOCK, lot.title()).badge("×" + lot.quantity())
                .field("重新计时", duration(lot, r)).field("费用", gold(relist ? r.publishFee() : cost))
                .field("锁定税率", Rules.Tax.percent(relist ? quote.rate() : lot.rate()))
                .field("合计扣款", gold(cost)).description("从付款成功时起重新计算剩余时间");
            if (lot.demand() && relist) subject.field("重新托管本金", gold(lot.price()));
            confirm(p, relist ? "付费重新上架" : "确认付费延期", subject.build(), "sell", back, who -> {
                require(!lot.auction() || can(who, "auction"), "没有发起拍卖权限。");
                done(who, app.listings.funding.renew(user(who), lot, r, quote.rate()),
                    relist ? "已重新上架。" : "已延期。", x -> app.browse.show(x, Query.of(View.MINE)));
            }, titleGold(cost));
        });
    }

    private void cancel(Player p, Lot lot, ItemStack item, boolean admin, Consumer<Player> back) {
        var subject = physical(lot, item).description(lot.demand() ? "退还托管本金，上架费不退" : "原物退回领取箱，已有出价全额退回").build();
        confirm(p, admin ? "管理员下架" : "确认下架", subject, admin ? "admin" : "use", back, who -> {
            if (admin) app.plugin.getLogger().info(who.getName() + " 请求管理下架 #" + lot.id());
            done(who, app.listings.cancel(user(who), lot, admin), "已下架，已安排退回。", back);
        });
    }

    void dismiss(Player p, Lot lot, Consumer<Player> back) {
        confirm(p, "移除收购记录", RISK.icon(PAPER, lot.title()).description("不影响退款，移除后不能从此处重发").build(),
            "use", back, who -> done(who, app.listings.dismiss(user(who), lot), "记录已移除。", back));
    }

    void collect(Player p, Lot lot, byte[] preview, Consumer<Player> back) {
        var subject = ItemPresentation.button(ItemPresentation.preview(lot.material(), preview), rules(),
            "#" + lot.id(), lot.title(), lot.quantity(), true, GOODS, "")
            .description("整份放入背包，需要一个空格").field("费用", "免费").build();
        confirm(p, "确认领取", subject, "use", back,
            who -> done(who, app.inventory.collect(who, lot), "已放入背包。", back));
    }
}
