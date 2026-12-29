package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;


/**
 * 用前置的 ChestMenu 描述页面，市场自己负责把它显示给一个玩家。
 * 切页直接替换内容或打开目标箱子，不先关闭旧箱子。所有点击仅认服务端槽位绑定。
 */
final class MarketWindows implements Listener {
    private final HotcocoMarket plugin;
    private final MarketSkin skin;
    private final Set<Window> visible = ConcurrentHashMap.newKeySet();
    private final ItemStack border = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);

    MarketWindows(HotcocoMarket plugin, MarketSkin skin) {
        this.plugin = plugin;
        this.skin = skin;
        border.editMeta(meta -> meta.customName(net.kyori.adventure.text.Component.space()));
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    private static Window current(Player p) {
        var top = p.getOpenInventory().getTopInventory();
        return top.getHolder(false) instanceof Window w && w.owner.equals(p.getUniqueId()) && !w.closed ? w : null;
    }

    /** 读取期间玩家主动关闭、翻页或跳到别处，迟到的结果不能把旧窗口再弹出来。 */
    BooleanSupplier origin(Player p) {
        Window w = current(p);
        if (w == null) {
            var source = p.getOpenInventory().getTopInventory();
            return () -> source.equals(p.getOpenInventory().getTopInventory());
        }
        long generation = w.generation;
        return () -> current(p) == w && generation == w.generation;
    }

    boolean showing(Player p, ChestMenu menu) {
        var w = current(p);
        return w != null && w.menu == menu;
    }

    void open(Player p, ChestMenu menu) {
        if (!plugin.active() || !p.isOnline() || !skin.available(p, menu.title())) return;
        if (!menu.allowed(p)) { denied(p); return; }
        var previous = current(p);
        if (previous != null && previous.menu.kind() == menu.kind() && menu.kind() != ChestMenu.Kind.CONFIRM
            && previous.menu.title().equals(menu.title()) && previous.inventory.getSize() == menu.layout().size()) {
            previous.draw(menu, menu.first());
            return;
        }
        var next = new Window(p, menu);
        var opened = p.openInventory(next.inventory);
        if (opened != null && current(p) == next) visible.add(next);
    }

    void update(Player p, int slot, UiButton button) {
        var w = current(p);
        if (w == null) return;
        w.inventory.setItem(slot, skin.display(button, w.wood));
        w.buttons[slot] = button;
    }

    private final class Window implements InventoryHolder {
        final UUID owner;
        final Inventory inventory;
        final boolean wood;
        ChestMenu menu;
        UiButton[] buttons;
        long generation;
        boolean closed, busy, submitted;

        Window(Player p, ChestMenu menu) {
            owner = p.getUniqueId();
            wood = skin.wood(menu.title());
            inventory = Bukkit.createInventory(this, menu.layout().size(), menu.title());
            draw(menu, menu.first());
        }
        @Override public Inventory getInventory() { return inventory; }

        void draw(ChestMenu next, Page page) {
            var layout = next.layout();
            var controls = new UiButton[layout.size()];
            next.fixed().forEach((i, button) -> controls[i] = button);
            for (int i = page.start(); i < page.end(); i++) {
                controls[next.slots().get(i - page.start())] = next.entry(i);
            }
            if (page.hasPrevious()) controls[layout.previous()] = turn(next, page, false);
            if (page.hasNext()) controls[layout.next()] = turn(next, page, true);

            // 先创建完整页面再换绑定，任一商品渲染失败时旧窗口仍可用。
            ItemStack[] items = new ItemStack[controls.length];
            for (int i = 0; i < items.length; i++) {
                if (buttons != null && buttons[i] == controls[i]) continue;
                if (controls[i] != null) items[i] = skin.display(controls[i], wood);
                else if (layout.border(i) && !wood) items[i] = border;
            }
            for (int i = 0; i < items.length; i++) {
                if (buttons == null || buttons[i] != controls[i]) inventory.setItem(i, items[i]);
            }
            menu = next;
            buttons = controls;
            generation++;
        }

        private UiButton turn(ChestMenu list, Page page, boolean forward) {
            int target = page.number() + (forward ? 1 : -1);
            int edge = forward ? page.pages() : 1;
            return Menu.pageButton(forward, page.number(), page.pages(), target, page.start(), page.end(), page.total(),
                who -> draw(list, Page.of(page.total(), list.slots().size(), target)),
                who -> draw(list, Page.of(page.total(), list.slots().size(), edge)));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof Window w)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || w.closed || w.busy || !(event.getWhoClicked() instanceof Player p) || current(p) != w) return;
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= w.buttons.length || w.buttons[slot] == null) return;
        UiClick key = switch (event.getClick()) {
            case LEFT -> UiClick.LEFT;
            case RIGHT -> UiClick.RIGHT;
            case SHIFT_LEFT -> UiClick.SHIFT_LEFT;
            case SHIFT_RIGHT -> UiClick.SHIFT_RIGHT;
            default -> null;
        };
        if (key == null) return;
        UiButton control = w.buttons[slot];
        var action = control.binding(key);
        if (action == null) {
            if (control.locked()) UiSound.DENIED.play(p);
            return;
        }
        boolean confirm = w.menu.kind() == ChestMenu.Kind.CONFIRM && slot == ChestLayout.CONFIRM;
        if (w.submitted && slot != ChestLayout.BACK && slot != w.menu.layout().bottomCenter()) return;
        // 只能在点击事件结束后切换容器。连点、过期回调和权限变化均须在执行前再次核实。
        w.busy = true;
        plugin.later(p, () -> {
            try {
                if (current(p) != w || w.buttons[slot] != control) return;
                if (!w.menu.allowed(p)) { p.closeInventory(); denied(p); return; }
                if (confirm) {
                    w.submitted = true;
                    update(p, slot, MarketStyle.Role.ARCHIVE.icon(Material.GRAY_DYE, "已提交")
                        .description("请查看结果提示，勿重复操作").build());
                    update(p, ChestLayout.CANCEL, MarketStyle.Role.ARCHIVE.icon(Material.PAPER, "查看结果")
                        .description("已提交的交易无法取消").build());
                }
                action.sound().play(p);
                action.action().accept(p);
            } catch (RuntimeException error) {
                plugin.problem(p, error);
            } finally {
                w.busy = false;
            }
        });
    }

    private static void denied(Player p) {
        UiSound.DENIED.play(p);
        UiText.send(p, "市场", UiTone.WARNING, "当前没有权限执行此操作。");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Window) event.setCancelled(true);
    }

    @EventHandler public void close(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof Window w) {
            w.closed = true;
            visible.remove(w);
        }
    }

    void shutdown() {
        for (var w : visible) {
            w.closed = true;
            // 插件停用后监听器不再拦截点击，先清空仅由本插件持有的展示箱。
            w.inventory.clear();
            var p = Bukkit.getPlayer(w.owner);
            if (p != null && Bukkit.isOwnedByCurrentRegion(p) && p.getOpenInventory().getTopInventory().getHolder(false) == w)
                p.closeInventory();
        }
        visible.clear();
    }
}
