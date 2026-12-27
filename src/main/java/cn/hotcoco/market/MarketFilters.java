package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.List;
import java.util.function.BiConsumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.Category;
import static org.bukkit.Material.*;

/** 每个窗口独有一份筛选草稿。只换按钮展示，不关窗、不移动光标、不重新查库。 */
final class MarketFilters extends Menu {
    record Choice(int slot, Category category, Material icon, String mark) {}

    // 服主从 1 开始数的第 11/12/13、20/21/22、29/30/31 格。
    static final List<Choice> GRID = List.of(
        new Choice(10, Category.BLOCK, BRICKS, "▤"),
        new Choice(11, Category.GEAR, IRON_PICKAXE, "⚔"),
        new Choice(12, Category.FOOD, BREAD, "🍖"),
        new Choice(19, Category.MINERAL, DIAMOND, "⛏"),
        new Choice(20, Category.MAGIC, ENCHANTED_BOOK, "⚗"),
        new Choice(21, Category.OTHER, BUNDLE, "♣"),
        new Choice(28, Category.REDSTONE, REDSTONE, "⚡"),
        new Choice(29, Category.TRAVEL, MINECART, "➜"),
        new Choice(30, Category.STORAGE, BARREL, "▣"));
    static final int FUNNEL = 2;
    static final int SORT = 40;
    private static final List<String> SORTS = List.of("上架时间", "总价", "数量", "截止时间");
    private static final List<String> HISTORY_SORTS = List.of("成交时间", "总价", "数量");

    private final Counts counts;
    private final BiConsumer<Player, Query> done;
    private Query selected;

    MarketFilters(Market app, Query initial, Counts counts, BiConsumer<Player, Query> done) {
        super(app);
        this.selected = initial;
        this.counts = counts;
        this.done = done;
    }

    static String order(Query query) {
        return sorts(query).get(query.sort()) + (query.desc() ? " ↓" : " ↑");
    }
    private static List<String> sorts(Query query) { return query.view().history() ? HISTORY_SORTS : SORTS; }

    void show(Player p) {
        var menu = child("▽", "分类筛选", "可连续选择", this::apply)
            .guide(GuideBook.builder("筛选说明", "操作技巧", selected.view().publicShelf()
                    ? "左边选物品，右边选出售方式" : "筛选当前个人列表，不影响其他玩家")
                .field("取消分类", "再点已选分类，或点顶部箱子")
                .field("排序", "比较器左键切换，右键反向")
                .field("完成", "点原位漏斗或左上箭头返回结果")
                .command("/market").build());
        controls((slot, button) -> menu.button(slot, button));
        open(p, menu);
    }

    private void apply(Player p) { done.accept(p, selected); }

    private void update(Player p, Query next) {
        selected = next;
        // 当前页面无翻页。按键始终读取 selected，所有位置和按键语义不随选中状态改变。
        Inventory inventory = p.getOpenInventory().getTopInventory();
        controls((slot, button) -> inventory.setItem(slot, button.display()));
    }

    private void controls(BiConsumer<Integer, UiButton> put) {
        int matches = counts.count(selected.view(), selected.category());
        put.accept(FUNNEL, UiButton.of(HOPPER, "▽", "完成筛选", UiTone.SUCCESS)
            .field("当前匹配", matches + " 份").field("排序", order(selected))
            .left("应用并返回商品列表", this::apply).build());
        put.accept(4, UiButton.of(CHEST, "⊞", "全部分类", selected.category() == null ? UiTone.ACTIVE : UiTone.INFO)
            .badge("(" + counts.count(selected.view(), null) + ")")
            .left("不限物品分类", p -> update(p, selected.choose(null))).build());

        for (Choice choice : GRID) {
            boolean active = choice.category() == selected.category();
            var entry = UiButton.of(choice.icon(), choice.mark(), choice.category().title,
                active ? UiTone.ACTIVE : UiTone.INFO)
                .badge("(" + counts.count(selected.view(), choice.category()) + ")");
            if (active) entry.badge("● 已选", UiTone.SUCCESS.color);
            put.accept(choice.slot(), entry.on(UiClick.LEFT, active ? "取消选择" : "选择此分类", UiSound.CHANGE,
                p -> update(p, selected.choose(selected.category() == choice.category() ? null : choice.category()))).build());
        }
        if (selected.view().publicShelf()) {
            put.accept(15, mode(View.MARKET, EMERALD, "∞", "全部在售"));
            put.accept(24, mode(View.FIXED, GOLD_INGOT, "¤", "一口价"));
            put.accept(33, mode(View.AUCTIONS, CLOCK, "⌛", "拍卖中"));
        }
        put.accept(SORT, UiControls.sort(sorts(selected), selected.sort(), selected.desc(),
            p -> update(p, selected.order((selected.sort() + 1) % sorts(selected).size(), selected.desc())),
            p -> update(p, selected.order(selected.sort(), !selected.desc())),
            p -> update(p, selected.order(0, true))));
        put.accept(51, UiButton.of(COMPASS, "↺", "重置筛选").description("保留搜索词和当前卖家")
            .left("恢复默认筛选与排序", p -> update(p, selected.clearFilters())).build());
    }

    private UiButton mode(View view, Material icon, String symbol, String title) {
        boolean active = selected.view() == view;
        var button = UiButton.of(icon, symbol, title, active ? UiTone.ACTIVE : UiTone.INFO)
            .badge("(" + counts.count(view, selected.category()) + ")");
        if (active) button.badge("● 已选", UiTone.SUCCESS.color);
        return button.on(UiClick.LEFT, "选择出售方式", UiSound.CHANGE,
            p -> update(p, selected.saleMode(view))).build();
    }
}
