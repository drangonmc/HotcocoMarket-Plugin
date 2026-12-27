package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class BrowseMenus extends Menu {
    private static final DateTimeFormatter DATE =
        DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    BrowseMenus(Market app) { super(app); }
    @Override void home(Player p) { show(p, Query.of(View.MARKET)); }

    void show(Player p, Query query) {
        show(p, query, 1, query.view().publicShelf() ? this::home : app.personal::center);
    }

    void seller(Player p, User seller, Consumer<Player> parent) {
        show(p, Query.of(View.MARKET).bySeller(seller), 1, parent);
    }

    private void show(Player p, Query query, int number, Consumer<Player> parent) {
        await(p, app.catalog.browse(user(p), query), result ->
            new Position(query.window(result.rows().start()), number, parent).display(p, result));
    }

    /** 查询和上一级随窗口保存；卖家用 UUID 精确匹配，不把商品名或昵称当作卖家。 */
    private final class Position {
        final Query query;
        final Consumer<Player> parent;
        int page;

        Position(Query query, int page, Consumer<Player> parent) {
            this.query = query;
            this.page = page;
            this.parent = parent;
        }

        void restore(Player p) { show(p, query, page, parent); }

        void apply(Player p, Query next) {
            if (next.window(query.offset()).equals(query)) restore(p);
            else show(p, next, 1, parent);
        }

        void display(Player p, Catalog.Page result) {
            var rows = result.rows();
            int count = rows.total();
            boolean publicShelf = query.view().publicShelf();
            boolean isSeller = query.seller() != null;
            boolean main = publicShelf && !isSeller;
            String title = isSeller ? "卖家商品" : publicShelf ? "玩家市场" : query.view().label;
            String summary = count == 0 ? "暂无商品" : count + " 份";
            var heading = ChestTitle.of(isSeller ? "☞" : "✦", title, summary, ChestTitle.TEAL);
            var menu = main ? ChestMenu.main(heading) : ChestMenu.child(heading, parent, BrowseMenus.this::home);
            menu.guide(GuideBook.builder(title + "说明", "操作技巧", "左键查看确认，右键查看详情与卖家")
                .field("筛选", "漏斗里连续选择，再点漏斗或箭头返回")
                .field("翻页", "Shift 加左键直达首页或末页")
                .field("搜索", "右键望远镜清空关键词")
                .field("取物", "个人中心的领取箱")
                .warning("请核对实际物品、数量和整份总价")
                .command("/market").help("market", "在聊天栏查看帮助")
                .right("刷新当前页", this::restore).build());

            menu.button(MarketFilters.FUNNEL, filter(result.counts(), count));
            menu.button(47, UiControls.search(query.view().history() ? "搜索交易" : "搜索商品和卖家", query.term(), count,
                who -> app.ui.search(app.plugin, who, "搜索商品或玩家", query.term(),
                    (x, text) -> safe(x, () -> apply(x, query.search(text))), this::restore),
                who -> apply(who, query.search(""))));

            if (publicShelf) {
                menu.button(6, app.personal.entrance(who -> app.personal.center(who, this::restore)));
                menu.button(51, UiButton.of(BARREL, "⚑", "商铺街").locked("正在加紧更新中"));
                if (main && result.pickups() > 0) {
                    menu.notification(UiControls.bell("待领 " + result.pickups() + " 份", who ->
                        show(who, Query.of(View.PICKUP), 1, this::restore)));
                }
            }
            if (isSeller) {
                menu.button(4, UiButton.of(PLAYER_HEAD, "☞", query.seller().name())
                    .description("只显示这位卖家的在售商品").left("刷新商品", this::restore).build());
                menu.button(48, UiButton.of(ARROW, "↩", "返回上一级")
                    .on(UiClick.LEFT, "返回原商品页面", UiSound.BACK, parent).build());
            } else if (main) {
                menu.button(4, UiButton.of(EMERALD, "↻", "刷新市场")
                    .description("左下角有指南，右上角进个人中心")
                    .left("刷新当前页", this::restore).build());
                if (!query.term().isBlank()) {
                    var back = UiButton.of(ARROW, "←", "返回上一级")
                        .left("清除搜索并回到货架", who -> apply(who, query.search(""))).build();
                    menu.button(0, back).button(48, back);
                }
            } else {
                menu.button(4, UiButton.of(COMPASS, "↻", query.view().label).left("刷新当前页", this::restore).build());
            }

            sections(menu, rows, (who, start) -> show(who, query.window(start), 1, parent));
            if (count == 0) menu.button(22, UiButton.of(ITEM_FRAME, "∅", emptyTitle(query.view()))
                .description("试试调整搜索词或筛选条件").build());
            menu.page(page).items(rows.items().size(), index -> {
                page = index / 28 + 1;
                Lot lot = rows.items().get(index);
                return product(p, lot, result.previews().get(lot.id()));
            });
            open(p, menu);
        }

        private UiButton filter(Counts counts, int matches) {
            var button = UiButton.of(HOPPER, "▽", "分类筛选")
                .field("分类", query.category() == null ? "全部" : query.category().title)
                .field("匹配", matches + " 份");
            if (query.view().publicShelf())
                button.field("出售方式", query.view() == View.MARKET ? "全部" : query.view().label);
            button.field("排序", MarketFilters.order(query))
                .left("选择分类和排序", who -> new MarketFilters(app, query, counts, this::apply).show(who));
            if (query.clearFilters().window(query.offset()).equals(query)) button.muted(UiClick.RIGHT, "暂无筛选可清除");
            else button.right("重置筛选与排序", who -> apply(who, query.clearFilters()));
            return button.build();
        }

        private UiButton product(Player player, Lot lot, byte[] bytes) {
            boolean history = query.view().history();
            boolean pickup = query.view() == View.PICKUP;
            String prefix = history || pickup ? "" : lot.auction() ? "拍卖 · " : "一口价 · ";
            var preview = ItemPresentation.preview(lot.material(), bytes);
            var item = ItemPresentation.button(preview, rules(), "#" + lot.id(), prefix + lot.title(), lot.quantity(), false)
                .field("卖家", lot.seller().name());
            if (pickup) return item.field("来源", lot.soldAt() > 0 ? "购买 / 竞拍成功" : "下架或到期退回")
                .left("确认领取", who -> app.trade.collect(who, lot, bytes, this::restore)).build();
            String label = history ? "成交价" : !lot.auction() ? "整份总价" : lot.bidder() == null ? "起拍总价" : "当前最高价";
            item.field(label, Component.text(money(lot.price()), UiTone.WARNING.color));
            if (lot.quantity() > 1) {
                var unit = BigDecimal.valueOf(lot.price(), rules().coin().decimals())
                    .divide(BigDecimal.valueOf(lot.quantity()), rules().coin().decimals() + 1, RoundingMode.HALF_UP);
                item.field("折合单价", "约 " + unit.stripTrailingZeros().toPlainString() + " " + rules().coin().name());
            }
            if (history) {
                item.field("买家", lot.bidder().name()).field("成交时间", DATE.format(Instant.ofEpochMilli(lot.soldAt())));
                if (query.view() == View.SOLD) item.field("税费", money(lot.fee())).field("应收", money(lot.price() - lot.fee()));
                return item.build();
            }
            item.field("剩余", remaining(lot));
            if (lot.mine(user(player))) item.left("管理这件商品", who -> detail(who, lot, false));
            else if (can(player, "buy")) item.left(lot.auction() ? "输入出价" : "查看购买确认", who -> detail(who, lot, true));
            else item.muted(UiClick.LEFT, "没有购买权限");
            return item.right("查看物品和卖家", who -> detail(who, lot, false)).build();
        }

        private void detail(Player p, Lot lot, boolean quick) {
            app.trade.detail(p, lot, this::restore, quick, query.seller() == null);
        }
    }

    private String emptyTitle(View view) {
        return switch (view) {
            case PICKUP -> "领取箱里没有待取物品";
            case SOLD, BOUGHT -> "暂无对应成交记录";
            case BIDS -> "暂无领先的拍卖";
            default -> "这里还没有商品";
        };
    }

    static String remaining(Lot lot) {
        long minutes = Math.max(0, (lot.ends() - System.currentTimeMillis() + 59999) / 60000);
        return minutes == 0 ? "等待结算" : minutes >= 1440 ? minutes / 1440 + "天 " + minutes % 1440 / 60 + "小时"
            : minutes >= 60 ? minutes / 60 + "小时 " + minutes % 60 + "分" : minutes + " 分钟";
    }
}
