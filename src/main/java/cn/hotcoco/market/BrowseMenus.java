package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class BrowseMenus extends Menu {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault());

    BrowseMenus(Market app) { super(app); }
    @Override void home(Player p) { show(p, Query.of(View.FIXED)); }

    void show(Player p, Query q) {
        show(p, q, q.view().publicShelf() ? this::home : app.personal::center);
    }
    void show(Player p, Query q, Consumer<Player> parent) {
        new Position(q, parent).load(p);
    }
    void directory(Player p) {
        var position = new Position(Query.of(View.FIXED), this::home);
        position.directory = true;
        position.load(p);
    }
    void seller(Player p, User user, Consumer<Player> parent) {
        if (user.id().equals(p.getUniqueId())) show(p, Query.of(View.MINE), parent);
        else show(p, Query.of(View.MARKET).bySeller(user), parent);
    }

    static View next(View view) {
        return switch (view) {
            case FIXED -> View.AUCTIONS;
            case AUCTIONS -> View.REQUESTS;
            case REQUESTS -> View.DIRECTORY;
            default -> View.FIXED;
        };
    }

    /** 每次新开市场创建独立导航状态，商品关键词和目录人名分别保存。 */
    private final class Position {
        private Query query;
        private final Consumer<Player> parent;
        private int page = 1;
        private long loading;
        private boolean directory;
        private String person = "";

        Position(Query q, Consumer<Player> parent) { this.query = q; this.parent = parent; }

        void load(Player p) {
            long request = ++loading;
            Query q = query;
            if (directory) {
                await(p, app.catalog.directory(user(p), person, q.sort(), q.desc(), q.offset()), data -> {
                    if (loading != request) return;
                    var rows = data.rows();
                    query = q.window(rows.start());
                    var menu = market(p, rows.total(), data.pickups(), null);
                    sections(menu, rows, this::window);
                    menu.page(page).items(rows.items().size(), index -> {
                        page = index / 28 + 1;
                        Trader t = rows.items().get(index);
                        return head(t.user(), "☞", t.user().name())
                            .description(t.bio().isBlank() ? "个人交易店铺" : t.bio())
                            .field("一口价", t.fixed() + " 份").field("拍卖", t.auctions() + " 份")
                            .field("收购", t.requests() + " 份")
                            .left("进入 " + t.user().name() + " 的店铺", x -> seller(x, t.user(), this::load)).build();
                    });
                    open(p, menu);
                });
            } else await(p, app.catalog.browse(user(p), q), data -> {
                if (loading == request) display(p, q, data);
            });
        }

        private void window(Player p, int offset) {
            query = query.window(offset);
            page = 1;
            load(p);
        }

        private void apply(Player p, Query next) {
            if (!query.equals(next.window(query.offset()))) {
                query = next;
                page = 1;
            }
            load(p);
        }

        private void cycle(Player p) {
            View target = next(directory ? View.DIRECTORY : query.view());
            directory = target == View.DIRECTORY;
            query = directory ? query.window(0) : query.saleMode(target);
            page = 1;
            load(p);
        }

        private void search(Player p, String value) {
            if (directory) {
                person = MarketException.clean(value, 64, true);
                window(p, 0);
            } else apply(p, query.search(value));
        }

        private ChestMenu.Builder market(Player p, int count, int waiting, Counts counts) {
            View mode = directory ? View.DIRECTORY : query.view();
            String label = directory ? "店铺目录" : "玩家市场";
            String term = directory ? person : query.term();
            var menu = ChestMenu.main(app.skin.title(p, ChestTitle.of("✦", label, count + (directory ? " 人" : " 份"), ChestTitle.TEAL), 6));
            var filter = UiButton.of(HOPPER, "▽", "分类筛选");
            if (directory) menu.button(2, filter.locked("店铺目录只按玩家名搜索"));
            else menu.button(2, filter.field("分类", !term.isEmpty() ? "搜索中，暂时停用"
                : query.selected().isEmpty() ? "全部" : "已选 " + query.selected().size() + " 类")
                .left("进入分类筛选", who -> new MarketFilters(app, query, counts, this::apply).show(who)).build());

            var sort = UiButton.of(COMPARATOR, "↕", "综合排序")
                .field("排序依据", query.sort() == 0 ? "上架时间" : "售价")
                .field("方向", query.desc() ? "倒序 ↓" : "正序 ↑")
                .left("切换上架时间或售价", who -> apply(who, query.order(1-query.sort(), query.desc())))
                .right("切换正序或倒序", who -> apply(who, query.order(query.sort(), !query.desc()))).build();
            menu.button(4, sort).guide(directory
                ? GuideBook.builder("店铺目录", "活跃交易者", "点击玩家头像查看其全部在售与收购")
                    .field("排序", "按最近上架或最低报价排列").field("搜索", "只查玩家名，自动排除自己").build()
                : GuideBook.builder("市场指南", "个人交易", "点击商品查看详情，下方切换交易类型")
                    .field("搜索", "只查商品名，清空关键词恢复分类")
                    .field("当前类型", mode.label).field("收货", "个人中心的领取箱").build());
            menu.button(6, app.personal.entrance(p, waiting, who -> app.personal.center(who, this::load)));
            menu.button(8, icon(EMERALD, "刷新市场").left("刷新当前页", this::load).build());
            Material type = switch (mode) {
                case AUCTIONS -> CLOCK;
                case REQUESTS -> GOLD_INGOT;
                case DIRECTORY -> PLAYER_HEAD;
                default -> EMERALD;
            };
            var control = UiButton.of(type, "⇄", mode.label, UiTone.ACTIVE)
                .description("一口价 → 限时拍卖 → 定点收购 → 店铺目录")
                .left("切换至" + next(mode).label, this::cycle);
            if (directory) control.skin(p.getUniqueId());
            menu.button(47, control.build());
            menu.button(51, UiControls.search(directory ? "搜索玩家名" : "搜索商品名", term, count,
                who -> app.ui.search(app.plugin, who, directory ? "搜索玩家名" : "搜索商品名", term, this::search,
                    this::load), who -> search(who, "")));
            return menu;
        }

        private void display(Player p, Query q, Catalog.Page data) {
            var rows = data.rows();
            query = q.window(rows.start());
            boolean own = q.view() == View.MINE;
            boolean shop = q.seller() != null;
            int count = rows.total();
            ChestMenu.Builder menu;
            if (shop || own) {
                User target = own ? user(p) : q.seller();
                menu = child(p, own ? "⚐" : "⌂", own ? "我的在售" : target.name() + " 的店铺", count + " 份", parent);
                menu.button(4, head(target, "☺", target.name())
                    .description(own ? "这里汇总你的全部交易" : data.bio().isBlank() ? "个人交易店铺" : data.bio())
                    .field("交易总数", count + " 份").build())
                    .guide(GuideBook.builder(own ? "在售管理" : "店铺指南", "全部类型",
                        own ? "点击商品可改价、付费延期或下架" : "点击商品查看详情、购买或供货")
                        .field("排列顺序", "最早上架的排在前面").build());
                menu.button(8, icon(EMERALD, "刷新列表").left("刷新当前页", this::load).build());
            } else if (q.view().publicShelf()) {
                menu = market(p, count, data.pickups(), data.counts());
            } else {
                var view = q.view();
                String tip = switch (view) {
                    case PICKUP -> "点击领取原物，退回的商品可右键付费重上架";
                    case BIDS -> "显示正在领先的拍卖，被超过会自动退款";
                    case BOUGHT -> "显示自己买到的商品和实际支付的金额";
                    default -> "显示售出商品、税费与应收金额";
                };
                menu = child(p, "☰", view.label, count + " 份", parent)
                    .button(4, UiButton.of(view == View.PICKUP ? CHEST : BOOK, "↻", view.label)
                        .description(tip).left("刷新当前页", this::load).build());
                if (view.history()) menu.button(51, UiControls.search("搜索记录", q.term(), count,
                    who -> app.ui.search(app.plugin, who, "搜索交易记录", q.term(), this::search, this::load),
                    who -> search(who, "")));
            }
            sections(menu, rows, this::window);
            menu.page(page).items(rows.items().size(), index -> {
                page = index / 28 + 1;
                Lot lot = rows.items().get(index);
                return product(p, lot, data.previews().get(lot.id()));
            });
            open(p, menu);
        }

        private UiButton product(Player p, Lot lot, byte[] bytes) {
            var preview = ItemPresentation.preview(lot.material(), bytes);
            String mark = "#" + lot.id();
            var item = ItemPresentation.button(preview, rules(), mark, lot.mode().title + " · " + lot.title(),
                lot.quantity(), false).field(lot.unfilled() ? "收购人" : "卖家", lot.seller().name());
            if (query.view() == View.PICKUP) {
                if (lot.unfilled()) {
                    item.description("收购已结束，托管款已安排退回。此处只保留订单记录")
                        .left("移除这条记录", who -> app.trade.dismiss(who, lot, this::load));
                } else item.left("确认领取", who -> app.trade.collect(who, lot, bytes, this::load));
                if (lot.returned() && can(p, "sell")) item.right("付费重新上架", who -> app.trade.renew(who, lot, this::load));
                return item.build();
            }

            item.field(query.view().history() ? "成交价" : lot.demand() ? "收购总价" : lot.auction() ? "当前价格" : "整份售价",
                gold(lot.price()));
            if (query.view().history()) {
                item.field("买家", lot.bidder().name()).field("成交时间", DATE.format(Instant.ofEpochMilli(lot.soldAt())));
                if (query.view() == View.SOLD) item.field("税费", gold(lot.fee())).field("应收", gold(lot.price() - lot.fee()));
                return item.build();
            }
            item.field("剩余", remaining(lot));
            var origin = query.seller() == null ? TradeMenus.Origin.PUBLIC : TradeMenus.Origin.SHOP;
            return item.left(lot.mine(user(p)) ? "管理这件商品" : "查看商品详情",
                who -> app.trade.detail(who, lot, this::load, origin)).build();
        }
    }

    static String remaining(Lot lot) {
        long seconds = Math.max(0, (lot.ends() - System.currentTimeMillis() + 999) / 1000);
        if (seconds == 0) return "等待结算";
        if (seconds < 60) return seconds + " 秒";
        long minutes = seconds / 60;
        return minutes >= 1440 ? minutes / 1440 + "天 " + minutes % 1440 / 60 + "小时"
            : minutes >= 60 ? minutes / 60 + "小时 " + minutes % 60 + "分" : minutes + " 分钟";
    }
}
