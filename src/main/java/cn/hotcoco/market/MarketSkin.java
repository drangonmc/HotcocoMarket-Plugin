package cn.hotcoco.market;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** 仅接受服主指定资源包的成功回执。绝不按“装过任意资源包”猜测支持情况。 */
final class MarketSkin implements Listener {
    private final HotcocoMarket plugin;
    private final UUID pack;
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private static final String NS = "hotcoco_market";
    private static final Key PANEL = Key.key(NS, "panel");
    private static final NamespacedKey TOOLTIP = new NamespacedKey(NS, "wood");
    private static final String TAG = "hotcoco-market-panel-v3";

    MarketSkin(HotcocoMarket plugin) {
        this.plugin = plugin;
        UUID id = null;
        if (plugin.getConfig().getBoolean("skin.enabled", false)) {
            try { id = UUID.fromString(plugin.getConfig().getString("skin.pack-id", "")); }
            catch (IllegalArgumentException e) { plugin.getLogger().warning("皮肤资源包编号无效，继续使用原版界面。"); }
        }
        pack = id;
        if (pack != null) plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler public void status(PlayerResourcePackStatusEvent event) {
        if (!pack.equals(event.getID())) return;
        Player p = event.getPlayer();
        if (event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED)
            loaded.add(p.getUniqueId());
        else if (loaded.remove(p.getUniqueId())) plugin.later(p, () -> {
            if (owns(p)) p.closeInventory();
        });
    }
    @EventHandler public void quit(PlayerQuitEvent event) { loaded.remove(event.getPlayer().getUniqueId()); }

    Component title(Player p, Component title, int rows) {
        if (!loaded.contains(p.getUniqueId()) || !(title instanceof TextComponent head)) return title;
        var parts = new ArrayList<>(head.children());
        if (parts.size() != 4) return title;
        // 首字符负间距，底图绘完退回原点。保持前置规定的标题结构。
        var background = Component.text((rows == 6 ? "\ue006" : rows == 5 ? "\ue005" : "\ue003") + "\ue002",
            NamedTextColor.WHITE).font(PANEL).decoration(TextDecoration.BOLD, false);
        parts.set(0, Component.empty().decorate(TextDecoration.BOLD).append(background)
            .append(Component.text(head.content(), head.color()).decoration(TextDecoration.BOLD, false))
            .append(parts.getFirst()));
        return head.content("\ue001 ").font(PANEL).children(parts.stream()
            .map(part -> part.font(Key.key("minecraft","default"))).toList()).insertion(TAG);
    }

    private boolean owns(Player p) { return TAG.equals(p.getOpenInventory().title().insertion()); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void open(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player p && TAG.equals(event.getView().title().insertion())) {
            if (!loaded.contains(p.getUniqueId())) { event.setCancelled(true); return; }
            render(event.getView().getTopInventory());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void clicked(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player p && owns(p)
            && (event.getRawSlot() == 45 || event.getRawSlot() == 53))
            p.getScheduler().execute(plugin, () -> repaint(p), null, 2L);
    }

    void repaint(Player p) { if (pack != null && owns(p)) render(p.getOpenInventory().getTopInventory()); }
    void repaintClock(Player p) { if (pack != null && owns(p)) style(p.getOpenInventory().getTopInventory(), 8); }

    private void render(Inventory top) {
        for (int slot = 0; slot < top.getSize(); slot++) style(top, slot);
    }

    private void style(Inventory top, int slot) {
        var stack = top.getItem(slot);
        if (stack == null || stack.isEmpty()) return;
        var meta = stack.getItemMeta();
        if (!(meta.customName() instanceof TextComponent name)) return;
        String text = name.content();
        if (stack.getType() == Material.GRAY_STAINED_GLASS_PANE && text.isBlank()) {
            top.setItem(slot, null);
            return;
        }
        if (TOOLTIP.equals(meta.getTooltipStyle())) return;
        meta.setTooltipStyle(TOOLTIP);
        String icon = model(text);
        if (icon != null && stack.getType() != Material.PLAYER_HEAD)
            meta.setItemModel(new NamespacedKey(NS, icon));
        var copy = stack.clone();
        copy.setItemMeta(meta);
        top.setItem(slot, copy);
    }

    private static String model(String name) {
        if (name.startsWith("#") || name.startsWith("✋") || name.startsWith("⚡ ")) return null;
        return switch (name.substring(name.indexOf(' ') + 1)) {
            case "分类筛选" -> "filter";
            case "综合排序" -> "sort";
            case "搜索商品名", "搜索玩家名", "搜索记录" -> "search";
            case "刷新市场", "刷新列表" -> "refresh";
            case "上架物品" -> "sell";
            case "我的在售" -> "mine";
            case "我的竞拍" -> "bids";
            case "领取箱" -> "pickup";
            case "交易记录" -> "history";
            case "我的商铺" -> "shop";
            case "市场管理" -> "admin";
            case "返回上一级" -> "back";
            case "返回主界面" -> "home";
            case "返回主菜单" -> "server";
            case "确认执行" -> "confirm";
            case "取消操作" -> "cancel";
            case "全部分类" -> "all";
            case "建筑方块" -> "blocks";
            case "装备工具" -> "gear";
            case "食物农产" -> "food";
            case "矿物材料" -> "mineral";
            case "附魔药水" -> "magic";
            case "收纳容器" -> "inventory";
            case "核对并上架" -> "publish";
            case "精确输入售价", "精准加价" -> "price";
            case "精确输入数量" -> "quantity";
            case "重置最低出价" -> "reset";
            case "确认购买" -> "buy";
            case "确认出价", "进入拍卖出价" -> "bid";
            case "下架退回" -> "withdraw";
            case "管理下架" -> "remove";
            default -> null;
        };
    }
}
