package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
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
            case "输入拍卖时长" -> "⌚";
            default -> "✧";
        };
        return UiButton.of(icon, mark, label);
    }
    ChestMenu.Builder child(String title, Consumer<Player> back) {
        String[] parts = title.split(" · ", 2);
        return child("✦", parts[0], parts.length > 1 ? parts[1] : "市场", back);
    }
    ChestMenu.Builder child(String symbol, String title, String status, Consumer<Player> back) {
        return ChestMenu.child(ChestTitle.of(symbol, title, status, ChestTitle.TEAL), back, this::home)
            .guide(GuideBook.builder(title + "说明", "导航", "左上角返回上一级，底部星星回市场")
                .command("/market").build());
    }
    void open(Player p, ChestMenu.Builder menu) { open(p, menu, "use"); }
    void open(Player p, ChestMenu.Builder menu, String permission) {
        app.ui.open(app.plugin, p, menu.access(player -> can(player, permission)).build());
    }
    void confirm(
        Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform) {
        app.ui.confirm(app.plugin, p,
            new Confirmation(ChestTitle.of("⚠", label, "请核对", ChestTitle.RED), subject, back, this::home,
                who -> can(who, permission), who -> safe(who, () -> perform.accept(who)), back));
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

    void sections(ChestMenu.Builder menu, Window<?> page, BiConsumer<Player, Integer> select) {
        if (page.start() > 0)
            menu.button(46,
                icon(Material.BOOK, "前一组")
                    .description("每组最多 " + Window.SIZE + " 条")
                    .left("看前一组", p -> select.accept(p, page.start() - Window.SIZE))
                    .build());
        if (page.start() + Window.SIZE < page.total())
            menu.button(52,
                icon(Material.BOOK, "后一组")
                    .description("共 " + page.total() + " 条 · 每组 " + Window.SIZE + " 条")
                    .left("看后一组", p -> select.accept(p, page.start() + Window.SIZE))
                    .build());
    }
}
