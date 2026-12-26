package cn.hotcoco.market;

import cn.hotcoco.api.text.Gradient;
import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class BrowseMenus extends Menu {
    private static final int[] POSITIONS = {9, 18, 27, 17, 26, 35};
    private static final Material[] ICONS = {BRICKS, IRON_PICKAXE, BREAD, DIAMOND, ENCHANTED_BOOK, BUNDLE};
    private static final DateTimeFormatter DATE =
        DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    BrowseMenus(Market app) { super(app); }
    @Override
    void home(Player p) {
        show(p, Query.of(View.MARKET));
    }
    void show(Player p, Query q) { await(p, app.catalog.browse(user(p), q), page -> display(p, q, page, 1)); }

    private void display(Player p, Query q, Catalog.Page page, int number) {
        var rows = page.rows();
        int size = rows.total();
        boolean root = q.view() == View.MARKET && q.shop() == null;
        String title = q.shop() != null ? q.shop().title() : q.view().label;
        var heading = Gradient.BRAND.text(title + " · " + size);
        var help = UiButton.of(EMERALD, "✦", "热可可市场", UiTone.ACTIVE)
                       .description("左键选购，右键查看实物和卖家")
                       .description("手持物品点右上角的纸，选择寄售或拍卖")
                       .description("成交、退回和流拍物品均到领取箱")
                       .left("查看玩法与费用", this::guide)
                       .right("刷新列表", who -> show(who, q))
                       .build();
        var menu = root ? ChestMenu.main(heading, help)
                        : ChestMenu.child(heading, q.shop() != null ? app.stores::directory : this::home, this::home);
        if (!root)
            menu.button(4,
                q.shop() == null ? help
                                 : app.stores.sign(q.shop(), p1 -> show(p1, Query.of(View.MARKET).at(q.shop()))));
        menu.button(1,
            UiControls.search("搜物品、店铺、玩家", q.term(), size,
                who -> ask(who, "输入名称或材质英文名", q.term(), x -> show(x, q), (x, s) -> show(x, q.search(s))),
                who -> show(who, q.search(""))));
        menu.button(2,
            UiControls.filter(q.category() == null ? "" : q.category().title, size,
                who -> filters(who, q), who -> show(who, q.choose(null))));
        menu.button(3,
            UiControls.sort(List.of(q.view().history() ? "成交时间" : "上架时间", "总价", "数量", "截止时间"), q.sort(),
                q.desc(),
                who -> show(who, q.order((q.sort() + 1) % 4, q.desc())),
                who -> show(who, q.order(q.sort(), !q.desc())), who -> show(who, q.order(0, true))));
        menu.button(5,
            icon(CLOCK, "拍卖场")
                .left("浏览拍卖", who -> show(who, Query.of(View.AUCTIONS).at(q.shop())))
                .right("只看一口价", who -> show(who, Query.of(View.FIXED).at(q.shop())))
                .build());
        menu.button(6,
            icon(BARREL, "商铺街")
                .left("浏览和搜索商铺", app.stores::directory)
                .right("创建或管理商铺", app.stores::manage)
                .build());
        var sell = icon(PAPER, "上架主手物品").description("可拆分数量，按整份总价成交");
        menu.button(7,
            can(p, "sell") ? sell.left("设置数量、售价和拍卖", app.trade::sell).build() : sell.locked("没有寄售权限"));
        if (root && page.pickups() + page.invitations() > 0) {
            menu.notification(
                UiControls.bell("待领取 " + page.pickups() + " 份 · 合作邀请 " + page.invitations() + " 封", who -> {
                    if (page.pickups() > 0)
                        show(who, Query.of(View.PICKUP));
                    else
                        app.stores.inbox(who);
                }));
        }
        for (var c : Category.values()) {
            int n = c.ordinal();
            menu.button(POSITIONS[n],
                UiControls.category(ICONS[n], c.title, "用漏斗清除分类", page.categories().getOrDefault(c, 0),
                    q.category() == c, who -> show(who, q.choose(c)), who -> show(who, q)));
        }
        menu.button(46,
            icon(WRITABLE_BOOK, "我的在售")
                .left("改价或下架", who -> show(who, Query.of(View.MINE)))
                .right("我领先的拍卖", who -> show(who, Query.of(View.BIDS)))
                .build());
        menu.button(47,
            icon(BOOK, "交易记录")
                .left("查看消费", who -> show(who, Query.of(View.BOUGHT)))
                .right("查看售出", who -> show(who, Query.of(View.SOLD)))
                .build());
        menu.button(48,
            icon(CHEST, "领取箱")
                .description("买到的商品和退回的物品都在这里")
                .left("打开领取箱", who -> show(who, Query.of(View.PICKUP)))
                .build());
        menu.button(50, icon(PLAYER_HEAD, "个人资料").left("钱包、记录与偏好", app.personal::profile).build());
        menu.button(51,
            icon(OAK_SIGN, "我的商铺")
                .left("创建或管理", app.stores::manage)
                .right("查看合作邀请", app.stores::inbox)
                .build());
        menu.button(52,
            icon(COMPASS, "重新浏览").left("刷新本页", who -> show(who, q)).right("回到全部商品", this::home).build());
        if (can(p, "admin"))
            menu.button(
                root ? 0 : 8, icon(REDSTONE_TORCH, "市场管理").left("状态、暂停与重载", app.personal::admin).build());
        menu.page(number);
        sections(menu, rows, (who, start) -> show(who, q.window(start)));
        if (size == 0) {
            var empty = icon(ITEM_FRAME, emptyTitle(q.view())).description("可调整搜索词或清除分类");
            if (root && can(p, "sell")) empty.left("上架主手物品", app.trade::sell);
            empty.right("回到全部商品", this::home);
            menu.button(22, empty.build());
        }
        // 入口只占边框，中间每页仍可放 28 份商品。
        menu.items(rows.items().size(), i -> product(p, rows.items().get(i), q, i / 28 + 1));
        open(p, menu);
    }

    private String emptyTitle(View view) {
        return switch (view) {
            case PICKUP -> "领取箱里没有待取物品";
            case SOLD, BOUGHT -> "暂无对应成交记录";
            case BIDS -> "暂无领先的拍卖";
            default -> "这里还没有商品";
        };
    }

    private void filters(Player p, Query q) {
        var menu =
            child("筛选商品", who -> show(who, q))
                .button(4, icon(HOPPER, "全部分类").left("清除物品分类", who -> show(who, q.choose(null))).build());
        for (var c : Category.values())
            menu.button(10 + c.ordinal(),
                icon(ICONS[c.ordinal()], c.title).left("按此分类筛选", who -> show(who, q.choose(c))).build());
        if (!q.view().history() && q.view() != View.PICKUP) {
            menu.button(29,
                icon(EMERALD, "全部在售")
                    .left("查看两种出售方式", who -> show(who, Query.of(View.MARKET).at(q.shop())))
                    .build());
            menu.button(31,
                icon(GOLD_INGOT, "一口价")
                    .left("只看直接购买", who -> show(who, Query.of(View.FIXED).at(q.shop())))
                    .build());
            menu.button(33,
                icon(CLOCK, "拍卖中").left("只看拍卖", who -> show(who, Query.of(View.AUCTIONS).at(q.shop()))).build());
        }
        open(p, menu);
    }

    private UiButton product(Player player, Lot lot, Query q, int page) {
        var type = Material.valueOf(lot.material());
        boolean history = q.view().history();
        boolean pickup = q.view() == View.PICKUP;
        String prefix = history || pickup ? "" : lot.auction() ? "拍卖 · " : "一口价 · ";
        var item = UiButton.of(type, "◆", prefix + lot.title(), UiTone.ITEM)
                       .badge("×" + lot.quantity())
                       .field("实际物品", Component.translatable(type.translationKey()))
                       .field("卖家", lot.merchant());
        Consumer<Player> back =
            who -> await(who, app.catalog.browse(user(who), q), result -> display(who, q, result, page));
        if (pickup)
            return item.field("来源", lot.soldAt() > 0 ? "购买 / 竞拍成功" : "下架或到期退回")
                .field("编号", "#" + lot.id())
                .left("确认领取", who -> app.trade.collect(who, lot, back))
                .build();
        item.field(history          ? "成交价"
                    : lot.auction() ? (lot.bidder() == null ? "起拍总价" : "当前最高价")
                                    : "一口总价",
                Component.text(money(lot.price()), UiTone.WARNING.color))
            .field("折合单价",
                "约 "
                    + BigDecimal.valueOf(lot.price(), rules().coin().decimals())
                        .divide(BigDecimal.valueOf(lot.quantity()), rules().coin().decimals() + 1, RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString()
                    + " " + rules().coin().name());
        if (history) {
            item.field("买家", lot.bidder().name())
                .field("成交时间", DATE.format(Instant.ofEpochMilli(lot.soldAt())))
                .field("编号", "#" + lot.id());
            if (q.view() == View.SOLD)
                item.field("税费", money(lot.fee())).field("应收", money(lot.price() - lot.fee()));
            return item.build();
        }
        item.field("剩余", remaining(lot)).field("编号", "#" + lot.id());
        if (lot.mine(user(player)))
            item.left("管理这件商品", who -> app.trade.detail(who, lot, back, false));
        else if (can(player, "buy"))
            item.left(lot.auction() ? "输入出价" : "查看购买确认", who -> app.trade.detail(who, lot, back, true));
        else
            item.muted(UiClick.LEFT, "没有购买权限");
        return item.right("查看物品和商家", who -> app.trade.detail(who, lot, back, false)).build();
    }

    static String remaining(Lot lot) {
        long minutes = Math.max(0, (lot.ends() - System.currentTimeMillis() + 59999) / 60000);
        return minutes == 0   ? "等待结算"
            : minutes >= 1440 ? minutes / 1440 + "天 " + minutes % 1440 / 60 + "小时"
            : minutes >= 60   ? minutes / 60 + "小时 " + minutes % 60 + "分"
                              : minutes + " 分钟";
    }

    private void guide(Player p) {
        await(p, app.catalog.quote(user(p)), quote -> {
            var r = quote.rules();
            var menu = child("市场指南", this::home)
                           .button(11,
                               icon(PAPER, "如何出售")
                                   .description("主手拿好物品，选择数量和整份总价")
                                   .field("每人上限", r.maxListings() + " 份")
                                   .field("一口价有效期", r.hours() + " 小时")
                                   .field("当前税率",
                                       Rules.Tax.percent(quote.rate()) + (r.tax().floating() ? " · 浮动" : " · 固定"))
                                   .description("上架锁定税率，成交后卖家承担")
                                   .build())
                           .button(13,
                               icon(CLOCK, "拍卖规则")
                                   .description("出价立即扣款，被超过时全额退回")
                                   .description("有人出价后卖家不能撤拍或调价")
                                   .field("最少加价", money(r.step()))
                                   .description("到期最高价者获得整份商品")
                                   .build())
                           .button(15,
                               icon(CHEST, "安全领取")
                                   .description("买到、退回的物品在领取箱")
                                   .description("请先空出一个背包格，不会丢在地上")
                                   .left("打开领取箱", who -> show(who, Query.of(View.PICKUP)))
                                   .build())
                           .button(30,
                               icon(OAK_SIGN, "商铺合作")
                                   .field("开店", money(r.createFee()))
                                   .field("改名", money(r.renameFee()))
                                   .description("最多 " + r.partners() + " 位合伙人，谁上架谁收款")
                                   .left("我的商铺", app.stores::manage)
                                   .build())
                           .button(32,
                               icon(WRITABLE_BOOK, "输入和帮助")
                                   .description("在文字框填好内容，按“搜索”提交")
                                   .description("价格输入总价，例如 12.50")
                                   .description("/hotcoco market help")
                                   .build());
            open(p, menu);
        });
    }
}
