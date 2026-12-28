package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import java.util.*;
import java.util.function.BiConsumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.Category;
import static org.bukkit.Material.*;

/** 顺序固定。将来增加分类按列表尾部追加，API 自动每页摆放 28 个。空选择表示全开。 */
final class MarketFilters extends Menu {
    record Choice(Category type, Material icon, String symbol) {}
    static final List<Choice> GRID = List.of(
        new Choice(Category.BLOCK, BRICKS, "▤"),
        new Choice(Category.GEAR, IRON_PICKAXE, "⚔"),
        new Choice(Category.FOOD, BREAD, "🍖"),
        new Choice(Category.MINERAL, DIAMOND, "⛏"),
        new Choice(Category.MAGIC, ENCHANTED_BOOK, "⚗"),
        new Choice(Category.REDSTONE, REDSTONE, "⚡"),
        new Choice(Category.STORAGE, BARREL, "▣"));

    private final Query query;
    private final Counts counts;
    private final EnumSet<Category> selected = EnumSet.noneOf(Category.class);
    private final BiConsumer<Player, Query> apply;
    private int page;

    MarketFilters(Market app, Query initial, Counts counts, BiConsumer<Player, Query> apply) {
        super(app);
        this.query = initial;
        this.counts = counts;
        this.apply = apply;
        selected.addAll(initial.selected());
    }

    void show(Player p) {
        var menu = child(p, "▽", "分类筛选", "可多选", who -> apply.accept(who, query.select(selected)))
            .button(4, all()).items(GRID.size(), i -> {
                page = i / 28;
                return category(GRID.get(i));
            });
        open(p, menu);
    }

    private UiButton all() {
        return UiButton.of(glow(CHEST, selected.isEmpty()), "⊞", "全部分类", UiTone.ACTIVE)
            .field("当前", selected.isEmpty() ? "全开" : "已选 " + selected.size() + " 类")
            .description("点击分类切换亮光，多选取并集")
            .description("左上箭头应用，搜索期间暂停分类")
            .left("恢复全部分类", who -> { selected.clear(); refresh(who); }).build();
    }

    private UiButton category(Choice choice) {
        boolean on = selected.contains(choice.type());
        return UiButton.of(glow(choice.icon(), on), choice.symbol(), choice.type().title, on ? UiTone.ITEM : UiTone.INFO)
            .badge("(" + counts.count(choice.type()) + ")")
            .description(on ? "● 已选中" : "○ 未选中")
            .on(UiClick.LEFT, on ? "取消选择此分类" : "选择此分类", UiSound.CHANGE, who -> {
                if (!selected.remove(choice.type())) selected.add(choice.type());
                refresh(who);
            }).build();
    }

    private void refresh(Player p) {
        var inventory = p.getOpenInventory().getTopInventory();
        inventory.setItem(4, all().display());
        for (int i = 0; i < 28 && 28 * page + i < GRID.size(); i++) {
            inventory.setItem(10 + (i / 7) * 9 + i % 7, category(GRID.get(28 * page + i)).display());
        }
        app.skin.repaint(p);
    }
}
