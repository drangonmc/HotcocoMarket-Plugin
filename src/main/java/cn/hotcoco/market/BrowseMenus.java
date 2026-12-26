package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class BrowseMenus extends Menu {
    private static final List<String> SORTS = List.of("上架时间", "总价", "数量", "截止时间");
    private static final List<String> HISTORY_SORTS = List.of("成交时间", "总价", "数量");
    private static final DateTimeFormatter DATE =
        DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    BrowseMenus(Market app) { super(app); }
    @Override
    void home(Player p) {
        show(p, Query.of(View.MARKET));
    }
    void show(Player p, Query q) { show(p, q, 1); }

    private void show(Player p, Query q, int number) {
        await(p, app.catalog.browse(user(p), q), page -> display(p, q, page, number));
    }

    // API 在同一窗口内翻页。跟随当前窗口的渲染位置，不缓存玩家或跨窗口复用菜单。
    private final class Position {
        final Query query;
        int page;

        Position(Query query, int page) {
            this.query = query;
            this.page = page;
        }

        void restore(Player p) { show(p, query, page); }
    }

    private void display(Player p, Query q, Catalog.Page page, int number) {
        var rows = page.rows();
        var position = new Position(q.window(rows.start()), number);
        boolean publicShelf = q.view().publicShelf();
        boolean root = publicShelf && q.shop() == null;
        String title = q.shop() == null ? q.view().label : q.shop().title();
        var heading = Component.text(title + " · " + rows.total());

        // 常驻功能只占首尾两排。两侧整列不放分类或个人操作，内部四行专用于商品。
        ChestMenu.Builder menu;
        if (root) {
            var guide = icon(EMERALD, "市场指南")
                .description("左键选购，右键查看商品")
                .description("要卖东西，请打开下方的个人中心")
                .left("查看玩法与费用", who -> guide(who, position::restore))
                .right("刷新当前页", position::restore).build();
            menu = ChestMenu.main(heading, guide);
            if (page.pickups() + page.invitations() > 0) {
                menu.notification(UiControls.bell("待取 " + page.pickups() + " 份 · 邀请 " + page.invitations() + " 封",
                    who -> app.personal.center(who, position::restore)));
            }
        } else if (publicShelf) {
            menu = ChestMenu.child(heading, app.stores::directory, this::home)
                .button(4, app.stores.sign(q.shop(), position::restore));
        } else {
            menu = ChestMenu.child(heading, app.personal::center, this::home)
                .button(4, icon(COMPASS, q.view().label).left("刷新当前页", position::restore).build());
        }

        menu.button(2, UiControls.search(q.view().history() ? "搜索交易" : "搜索商品和商家", q.term(), rows.total(),
            who -> ask(who, "输入名称或材质英文名", q.term(), position::restore,
                (x, s) -> show(x, q.search(s))),
            who -> show(who, q.search(""))));
        if (publicShelf) {
            menu.button(6, icon(BARREL, "商铺街").left("浏览与搜索商铺", app.stores::directory).build());
            menu.button(51, app.personal.entrance(who -> app.personal.center(who, position::restore)));
        }
        menu.button(publicShelf ? 47 : 6, filterEntrance(position, page.categories()));
        sections(menu, rows, (who, start) -> show(who, q.window(start)));
        if (rows.total() == 0) {
            menu.button(22, icon(ITEM_FRAME, emptyTitle(q.view()))
                .description("试试调整搜索词或筛选条件").build());
        }
        menu.page(number).items(rows.items().size(), i -> {
            position.page = i / 28 + 1;
            return product(p, rows.items().get(i), position.query, position.page);
        });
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

    private UiButton filterEntrance(Position position, Map<Category, Integer> counts) {
        Query q = position.query;
        var button = icon(HOPPER, "分类筛选")
            .field("分类", q.category() == null ? "全部" : q.category().title);
        if (q.view().publicShelf()) button.field("出售方式", q.view() == View.MARKET ? "全部" : q.view().label);
        button.field("排序", sorts(q).get(q.sort()) + (q.desc() ? " ↓" : " ↑"))
            .left("选择分类和排序", who -> filters(who, position, counts));
        if (q.category() != null || q.view() == View.FIXED || q.view() == View.AUCTIONS || q.sort() != 0 || !q.desc()) {
            button.right("重置筛选与排序", who -> show(who, q.clearFilters()));
        }
        return button.build();
    }

    private List<String> sorts(Query q) { return q.view().history() ? HISTORY_SORTS : SORTS; }

    private void filters(Player p, Position position, Map<Category, Integer> counts) {
        Query q = position.query;
        // 分类数字沿用当前查询的统计。打开二级菜单无需再查一次商品或物品内容。
        int total = counts.values().stream().mapToInt(Integer::intValue).sum();
        var menu = child("分类筛选", position::restore)
            .button(4, UiControls.category(CHEST, "全部分类", "保留搜索词和出售方式", total,
                q.category() == null, who -> show(who, q.choose(null)), position::restore));
        boolean publicShelf = q.view().publicShelf();
        int lower = publicShelf ? 20 : 29;
        addCategory(menu, 11, BRICKS, Category.BLOCK, q, counts);
        addCategory(menu, 13, IRON_PICKAXE, Category.GEAR, q, counts);
        addCategory(menu, 15, BREAD, Category.FOOD, q, counts);
        addCategory(menu, lower, DIAMOND, Category.MINERAL, q, counts);
        addCategory(menu, lower + 2, ENCHANTED_BOOK, Category.MAGIC, q, counts);
        addCategory(menu, lower + 4, BUNDLE, Category.OTHER, q, counts);

        if (publicShelf) {
            menu.button(38, saleMode(q, View.MARKET, EMERALD, "全部在售"));
            menu.button(40, saleMode(q, View.FIXED, GOLD_INGOT, "一口价"));
            menu.button(42, saleMode(q, View.AUCTIONS, CLOCK, "拍卖中"));
        }
        var choices = sorts(q);
        menu.button(47, UiControls.sort(choices, q.sort(), q.desc(),
            who -> show(who, q.order((q.sort() + 1) % choices.size(), q.desc())),
            who -> show(who, q.order(q.sort(), !q.desc())),
            who -> show(who, q.order(0, true))));
        menu.button(51, icon(COMPASS, "重置筛选").description("保留搜索词与当前商铺")
            .left("清除分类并恢复默认排序", who -> show(who, q.clearFilters())).build());
        open(p, menu);
    }

    private void addCategory(ChestMenu.Builder menu, int slot, Material item, Category category, Query q,
        Map<Category, Integer> counts) {
        menu.button(slot, UiControls.category(item, category.title, "只看此类物品", counts.getOrDefault(category, 0),
            q.category() == category, who -> show(who, q.choose(category)), who -> show(who, q)));
    }

    private UiButton saleMode(Query q, View mode, Material item, String label) {
        boolean active = q.view() == mode;
        var button = UiButton.of(item, "◆", label, active ? UiTone.ACTIVE : UiTone.INFO);
        if (active) button.badge("当前");
        return button.left("按出售方式浏览", who -> show(who, q.saleMode(mode))).build();
    }

    private UiButton product(Player player, Lot lot, Query q, int page) {
        var type = Material.valueOf(lot.material());
        boolean history = q.view().history();
        boolean pickup = q.view() == View.PICKUP;
        String prefix = history || pickup ? "" : lot.auction() ? "拍卖 · " : "一口价 · ";
        var item = UiButton.of(type, "◆", prefix + lot.title(), UiTone.INFO)
                       .badge("×" + lot.quantity())
                       .field("实际物品", Component.translatable(type.translationKey()))
                       .field("卖家", lot.merchant());
        Consumer<Player> back = who -> show(who, q, page);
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

    private void guide(Player p, Consumer<Player> back) {
        await(p, app.catalog.quote(user(p)), quote -> {
            var r = quote.rules();
            var menu = child("市场指南", back)
                           .button(11,
                               icon(PAPER, "如何出售")
                                   .description("拿好物品，从个人中心选择上架物品")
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
                                   .description("从个人中心进入领取箱")
                                   .build())
                           .button(30,
                               icon(OAK_SIGN, "商铺合作")
                                   .field("开店", money(r.createFee()))
                                   .field("改名", money(r.renameFee()))
                                   .description("最多 " + r.partners() + " 位合伙人，谁上架谁收款")
                                   .description("从个人中心进入我的商铺")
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
