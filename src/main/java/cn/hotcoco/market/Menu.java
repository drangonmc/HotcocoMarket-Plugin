package cn.hotcoco.market;

import cn.hotcoco.api.text.Gradient;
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
    static UiButton.Builder icon(Material icon, String label) { return UiButton.of(icon, "◆", label); }
    ChestMenu.Builder child(String title, Consumer<Player> back) {
        return ChestMenu.child(Gradient.BRAND.text(title), back, this::home);
    }
    void open(Player p, ChestMenu.Builder menu) { open(p, menu, "use"); }
    void open(Player p, ChestMenu.Builder menu, String permission) {
        app.ui.open(app.plugin, p, menu.access(player -> can(player, permission)).build());
    }
    void confirm(
        Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform) {
        app.ui.confirm(app.plugin, p,
            new Confirmation(Gradient.BRAND.text(label), subject, back, this::home,
                who -> can(who, permission), who -> safe(who, () -> perform.accept(who)), back));
    }
    void ask(Player p, String title, String current, Consumer<Player> back, BiConsumer<Player, String> action) {
        app.ui.search(app.plugin, p, title, current, (who, value) -> {
            if (!can(who, "use")) return;
            try {
                action.accept(who, value);
            } catch (MarketException bad) {
                app.plugin.problem(who, bad);
                back.accept(who);
            }
        }, back);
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
            menu.button(36,
                icon(Material.BOOK, "前一组")
                    .description("每组最多 " + Window.SIZE + " 条")
                    .left("看前一组", p -> select.accept(p, page.start() - Window.SIZE))
                    .build());
        if (page.start() + Window.SIZE < page.total())
            menu.button(44,
                icon(Material.BOOK, "后一组")
                    .description("共 " + page.total() + " 条 · 每组 " + Window.SIZE + " 条")
                    .left("看后一组", p -> select.accept(p, page.start() + Window.SIZE))
                    .build());
    }
}
