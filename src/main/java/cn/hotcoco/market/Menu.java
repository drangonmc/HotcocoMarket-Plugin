package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.inventory.ItemStack;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.concurrent.CompletableFuture;
import java.util.function.*;
import static cn.hotcoco.market.Model.*;

/** 每次只向本次操作的玩家返回界面，钱物的结算不依赖他是否还在线。 */
abstract class Menu {
    final Market app;
    Menu(Market app) { this.app = app; }
    static User user(Player player) { return new User(player.getUniqueId(), player.getName()); }
    static boolean can(Player p, String permission) {
        return p.hasPermission("hotcocomarket.use") && p.hasPermission("hotcocomarket." + permission);
    }
    Rules rules() { return app.db.rules; }
    String money(long value) { return rules().money(value); }
    void home(Player player) { app.browse.home(player); }
    static UiButton.Builder icon(Material icon, String label) {
        String mark = switch (label) {
            case "个人中心" -> "☺";
            case "个人资料" -> "✎";
            case "我的在售" -> "⚐";
            case "我的竞拍" -> "⚔";
            case "我的商铺" -> "〒";
            case "上架物品" -> "↑";
            case "领取箱" -> "⬇";
            case "交易记录" -> "☰";
            case "出售方式" -> "⇄";
            case "整份售价" -> "$";
            case "起拍总价" -> "⚖";
            case "核对并上架" -> "☑";
            case "调整总价" -> "↕";
            case "限时拍卖" -> "⌛";
            case "参与竞拍" -> "⚡";
            case "整份购买" -> "✔";
            case "累计买入" -> "↙";
            case "累计售出" -> "↗";
            case "物品概览" -> "▦";
            case "市场管理" -> "⚙";
            case "营业中", "暂停新交易" -> "☀";
            case "恢复营业" -> "▷";
            case "更新市场规则" -> "↻";
            case "仅对新操作生效" -> "※";
            case "前一组" -> "⏪";
            case "后一组" -> "⏩";
            case "新单税率" -> "%";
            case "重载设置" -> "⟲";
            case "异常核对" -> "⚠";
            case "管理下架" -> "☒";
            case "刷新市场", "刷新列表" -> "↻";
            case "固定拍卖时长" -> "⌚";
            default -> "✧";
        };
        return UiButton.of(icon, mark, label);
    }
    Component gold(long value) { return Component.text(money(value), NamedTextColor.GOLD); }
    Component titleGold(long value) { return Component.text(money(value), ChestTitle.GOLD); }

    static String caption(String title) {
        return title.replace('[', '［').replace(']', '］').replace('§', ' ').strip();
    }

    static UiButton.Builder head(User user, String symbol, String name) {
        return UiButton.of(Material.PLAYER_HEAD, symbol, name).skin(user.id());
    }

    static ItemStack glow(Material type, boolean active) {
        var item = new ItemStack(type);
        item.editMeta(meta -> meta.setEnchantmentGlintOverride(active));
        return item;
    }

    ChestMenu.Builder child(Player viewer, String symbol, String title, String status, Consumer<Player> back) {
        return ChestMenu.child(app.skin.title(viewer, ChestTitle.of(symbol, title, status, ChestTitle.TEAL), 6), back, this::home);
    }
    void open(Player p, ChestMenu.Builder menu) { open(p, menu, "use"); }
    void open(Player p, ChestMenu.Builder menu, String permission) {
        var built = menu.access(player -> can(player, permission)).build();
        app.ui.open(app.plugin, p, built);
    }
    void confirm(Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform) {
        confirm(p, label, subject, permission, back, perform, Component.text("请核对", ChestTitle.RED));
    }
    void confirm(Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform,
                 Component status) {
        var menu = new Confirmation(app.skin.title(p, ChestTitle.of("⚠", label, status), 3), subject, back, this::home,
            who -> can(who, permission), who -> safe(who, () -> perform.accept(who)), back).menu();
        app.ui.open(app.plugin, p, menu);
    }
    void ask(Player p, String title, String current, Consumer<Player> back, BiConsumer<Player, String> action) {
        app.input.open(p, title, "value", title, current, "use", back, action);
    }
    void safe(Player p, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException error) {
            app.plugin.problem(p, error);
        }
    }
    <T> void await(Player p, CompletableFuture<T> task, Consumer<T> next) {
        task.whenComplete((value, error) -> app.plugin.later(p, () -> safe(p, () -> {
            if (error != null)
                app.plugin.problem(p, error);
            else if (can(p, "use"))
                next.accept(value);
        })));
    }
    void done(Player p, CompletableFuture<Void> task, String text, Consumer<Player> back) {
        await(p, task, v -> {
            UiText.send(p, "市场", UiTone.SUCCESS, text);
            back.accept(p);
        });
    }

    // 112 条及以下由 0.6.0 在原窗口翻页。更大的列表按 28 条查询，仍只在同一对角落放可用导航。
    void sections(ChestMenu.Builder menu, Window<?> rows, BiConsumer<Player, Integer> select) {
        if (rows.total() <= Window.SIZE) return;
        int last = (rows.total() - 1) / 28;
        int page = rows.start() / 28;
        for (boolean forward : new boolean[] {false, true}) {
            int next = page + (forward ? 1 : -1);
            if (next < 0 || next > last) continue;
            int end = forward ? last : 0;
            String hint = "前往第 " + (next + 1) + " 页";
            Consumer<Player> turn = who -> select.accept(who, next * 28);
            menu.button(forward ? 53 : 45, UiButton.of(Material.ARROW, forward ? "▶" : "◀",
                    forward ? "下一页" : "上一页", UiTone.PAGE)
                .badge((page + 1) + " / " + (last + 1))
                .on(UiClick.LEFT, hint, UiSound.PAGE, turn).on(UiClick.RIGHT, hint, UiSound.PAGE, turn)
                .on(UiClick.SHIFT_LEFT, forward ? "直达末页" : "直达首页", UiSound.PAGE,
                    who -> select.accept(who, end * 28)).build());
        }
    }
}
