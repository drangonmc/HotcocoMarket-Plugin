package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.math.BigDecimal;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class TradeMenus extends Menu {
    TradeMenus(Market app) { super(app); }

    void sell(Player p) {
        if (!can(p, "sell")) return;
        var item = p.getInventory().getItemInMainHand().clone();
        if (item.isEmpty() || item.getAmount() > item.getMaxStackSize()
            || rules().denied().contains(item.getType().name())) {
            UiText.send(p, "市场", UiTone.WARNING, "请在主手拿好一叠可出售的物品，再点上架。");
            return;
        }
        await(p, app.catalog.quote(user(p)), quote -> edit(p, item, quote, item.getAmount(), 0, 0));
    }

    private String raw(long price) { return BigDecimal.valueOf(price, rules().coin().decimals()).toPlainString(); }

    private void edit(Player p, ItemStack hand, Quote quote, int qty, long price, int minutes) {
        boolean auction = minutes > 0;
        var r = quote.rules();
        Consumer<Player> back = who -> edit(who, hand, quote, qty, price, minutes);
        var menu = child("上架 · " + (auction ? "发起拍卖" : "一口价"), app.personal::center);
        menu.button(4,
            icon(hand.getType(), ItemNames.name(hand, r))
                .badge("×" + qty)
                .field("实际物品", Component.translatable(hand.getType().translationKey()))
                .field("卖家", quote.shop() == null ? p.getName() : quote.shop().title() + " · " + p.getName())
                .description("确认前请勿更换主手物品")
                .build());
        menu.button(11,
            UiControls.stepper(CHEST, "出售数量", qty, 1, hand.getAmount(), "个", "",
                (who, amount) -> edit(who, hand, quote, amount, price, minutes)));
        menu.button(13,
            icon(GOLD_INGOT, auction ? "起拍总价" : "整份售价")
                .field("当前", price == 0 ? "请设置总价" : money(price))
                .description("点击后输入数字，按“搜索”提交")
                .left("直接输入金额",
                    who -> ask(who, auction ? "起拍总价" : "整份售价", price == 0 ? "" : raw(price), back,
                        (x, s) -> edit(x, hand, quote, qty, r.parse(s), minutes)))
                .build());
        var mode = icon(CLOCK, "出售方式")
                       .field("当前", auction ? "限时拍卖" : "一口价")
                       .description("拍卖有人出价后不可自行更改或撤回");
        menu.button(15,
            r.auctions() && can(p, "auction")
                ? mode.left(auction ? "改成一口价" : "改成限时拍卖",
                          who -> edit(who, hand, quote, qty, price, auction ? 0 : r.minutes()))
                      .build()
                : mode.locked("当前只可直接出售"));
        if (auction) {
            menu.button(29,
                UiControls.stepper(REPEATER, "拍卖时长", minutes, r.minMinutes(), r.maxMinutes(), "分钟", "",
                    (who, value) -> edit(who, hand, quote, qty, price, value)));
            menu.button(33,
                icon(WRITABLE_BOOK, "输入拍卖时长")
                    .field("范围", r.minMinutes() + " 至 " + r.maxMinutes() + " 分钟")
                    .field("最少加价", money(r.step()))
                    .left("填写分钟数",
                        who -> ask(who, "拍卖时长（分钟）", "" + minutes, back,
                            (x, s) -> {
                                require(s.matches("[0-9]{1,5}"), "请填写整数分钟数。");
                                int value = Integer.parseInt(s);
                                require(value >= r.minMinutes() && value <= r.maxMinutes(), "拍卖时长超出范围。");
                                edit(x, hand, quote, qty, price, value);
                            }))
                    .build());
        }
        long fee = Rules.Tax.fee(price, quote.rate());
        var preview = icon(EMERALD, "核对并上架")
                          .field("锁定税率", Rules.Tax.percent(quote.rate()))
                          .field("有效期", auction ? minutes + " 分钟" : r.hours() + " 小时")
                          .field(auction ? "按起拍价实收" : "售出实收", money(price - fee));
        menu.button(31,
            price == 0
                ? preview.locked("先点击金锭填写总价")
                : preview
                      .left("查看上架确认",
                          who -> safe(who,
                              () -> {
                                  var goods = ItemNames.goods(hand, qty, r);
                                  require(goods.data().length <= r.maxBytes(), "这件物品内容过多，无法上架。");
                                  var draft = new Draft(user(who), quote.shop() == null ? null : quote.shop().id(),
                                      goods, price, minutes, quote.rate(), r);
                                  var subject = icon(hand.getType(), goods.title())
                                                    .badge("×" + qty)
                                                    .field(auction ? "起拍总价" : "整份售价", money(price))
                                                    .field("税率", Rules.Tax.percent(quote.rate()))
                                                    .field("预计实收", money(price - fee))
                                                    .field("有效期", auction ? minutes + " 分钟" : r.hours() + " 小时")
                                                    .description("从主手取出并寄存在市场")
                                                    .build();
                                  confirm(who, "确认上架", subject, auction ? "auction" : "sell", back,
                                      x -> done(x, app.inventory.consign(x, hand, draft), "上架成功。", this::home));
                              }))
                      .build());
        open(p, menu, "sell");
    }

    void detail(Player p, Lot shown, Consumer<Player> back, boolean quickBuy) {
        await(p, app.catalog.detail(shown), detail -> {
            Lot lot = detail.lot();
            var item = ItemStack.deserializeBytes(detail.data());
            if (quickBuy) {
                buy(p, lot, item, back);
                return;
            }
            var menu = child("商品详情 · #" + lot.id(), back);
            menu.button(13,
                physical(lot, item)
                    .field("分类", lot.category().title)
                    .field("剩余", BrowseMenus.remaining(lot))
                    .field("总价", money(lot.price()))
                    .build());
            var player =
                icon(PLAYER_HEAD, lot.seller().name())
                    .description(detail.profile().bio().isBlank() ? "卖家暂未填写简介" : detail.profile().bio())
                    .left(
                        "按卖家名搜索", who -> app.browse.show(who, Query.of(View.MARKET).search(lot.seller().name())));
            menu.button(11, player.build());
            if (detail.shop() != null)
                menu.button(15,
                    app.stores.sign(
                        detail.shop(), who -> app.browse.show(who, Query.of(View.MARKET).at(detail.shop()))));
            if (lot.auction())
                menu.button(4,
                    icon(CLOCK, "限时拍卖")
                        .field("最少加价", money(lot.step()))
                        .field("最高出价者", lot.bidder() == null ? "暂无" : lot.bidder().name())
                        .build());
            if (lot.mine(user(p))) {
                var adjust = icon(GOLD_INGOT, "调整总价")
                                 .field("当前税率", Rules.Tax.percent(lot.rate()))
                                 .field("当前实收", money(lot.price() - lot.fee()));
                boolean editable = lot.bidder() == null && can(p, "sell");
                menu.button(30,
                    editable ? adjust.left("输入新总价", who -> changePrice(who, lot, item, back)).build()
                             : adjust.locked("已有出价或无改价权限"));
                menu.button(32,
                    UiControls.danger(RED_DYE, "下架", "原物退至你的领取箱", lot.bidder() == null ? "" : "已经有人出价",
                        who -> cancel(who, lot, item, false, back)));
            } else {
                var action =
                    icon(EMERALD, lot.auction() ? "参与竞拍" : "整份购买").field("当前金额", money(lot.price()));
                menu.button(31,
                    can(p, "buy") ? action
                                        .left(lot.auction() ? "填写出价" : "核对总价",
                                            who -> safe(who, () -> buy(who, lot, item, back)))
                                        .build()
                                  : action.locked("无购买权限"));
            }
            if (can(p, "admin"))
                menu.button(40,
                    UiControls.danger(BARRIER, "管理下架", "原物退卖家，已有出价全额退回", "",
                        who -> cancel(who, lot, item, true, back)));
            open(p, menu);
        });
    }

    private UiButton.Builder physical(Lot lot, ItemStack original) {
        var button = UiButton.of(original.getType(), "◆", lot.title(), UiTone.INFO)
                         .badge("×" + lot.quantity())
                         .field("实际物品", Component.translatable(original.getType().translationKey()))
                         .field("卖家", lot.merchant())
                         .field("编号", "#" + lot.id());
        var meta = original.getItemMeta();
        if (meta instanceof Damageable wear && wear.hasDamage())
            button.field("已损耗", String.valueOf(wear.getDamage()));
        var enchants = meta instanceof EnchantmentStorageMeta book ? book.getStoredEnchants() : meta.getEnchants();
        enchants.entrySet().stream().limit(8).forEach(e -> button.line(e.getKey().displayName(e.getValue())));
        if (meta.hasLore() && meta.lore() != null)
            meta.lore()
                .stream()
                .limit(5)
                .map(ItemNames::plain)
                .filter(s -> !s.isBlank())
                .forEach(s -> button.field("原说明", s));
        return button;
    }

    private void buy(Player p, Lot lot, ItemStack item, Consumer<Player> back) {
        if (!can(p, "buy")) return;
        if (!lot.auction()) {
            purchase(p, lot, item, lot.price(), back);
            return;
        }
        long min = lot.nextBid();
        require(min <= rules().maximum(), "当前已达到最高可出价金额。");
        ask(p, "出价至少 " + money(min), raw(min), back, (who, text) -> {
            long amount = rules().parse(text);
            require(amount >= min, "出价至少 " + money(min));
            purchase(who, lot, item, amount, back);
        });
    }

    private void purchase(Player p, Lot lot, ItemStack item, long amount, Consumer<Player> back) {
        boolean auction = lot.auction();
        var subject =
            physical(lot, item)
                .field("立即扣款", money(amount))
                .description(auction ? "被超过时自动全额退款，到期最高者得标" : "整份放入领取箱，成交后不能撤销")
                .build();
        confirm(p, auction ? "确认出价" : "确认购买", subject, "buy", back,
            who -> done(who, app.listings.purchase(user(who), lot, amount),
                auction ? "出价成功，已托管出价。" : "购买成功，物品已放入领取箱。",
                x -> app.browse.show(x, Query.of(auction ? View.BIDS : View.PICKUP))));
    }

    private void changePrice(Player p, Lot lot, ItemStack item, Consumer<Player> back) {
        ask(p, "新总价", raw(lot.price()), back, (who, text) -> {
            long price = rules().parse(text);
            var subject = physical(lot, item)
                              .field("旧总价", money(lot.price()))
                              .field("新总价", money(price))
                              .field("预计实收", money(price - Rules.Tax.fee(price, lot.rate())))
                              .build();
            confirm(who, "确认改价", subject, "sell", back,
                x -> done(x, app.listings.price(user(x), lot, price), "价格已更新。", back));
        });
    }

    private void cancel(Player p, Lot lot, ItemStack item, boolean admin, Consumer<Player> back) {
        var subject = physical(lot, item).description("原物退卖家领取箱，已有出价原路退回。").build();
        confirm(p, admin ? "管理员下架" : "确认下架", subject, admin ? "admin" : "use", back, who -> {
            if (admin) app.plugin.getLogger().info(who.getName() + " 请求管理下架 #" + lot.id());
            done(who, app.listings.cancel(user(who), lot, admin), "已下架，原物退回卖家领取箱。", back);
        });
    }

    void collect(Player p, Lot lot, Consumer<Player> back) {
        var subject = icon(valueOf(lot.material()), lot.title())
                          .badge("×" + lot.quantity())
                          .description("整份放入背包，需要一个空格")
                          .field("费用", "免费")
                          .build();
        confirm(p, "确认领取", subject, "use", back,
            who -> done(who, app.inventory.collect(who, lot), "已放入背包。", back));
    }
}
