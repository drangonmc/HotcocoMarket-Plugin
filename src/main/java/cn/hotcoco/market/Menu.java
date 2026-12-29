package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import static cn.hotcoco.market.MarketStyle.Role.*;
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
    Component gold(long value) { return MarketStyle.money(money(value)); }
    Component titleGold(long value) { return Component.text(money(value), ChestTitle.GOLD); }

    static String caption(String title) {
        return title.replace('[', '［').replace(']', '］').replace('§', ' ').strip();
    }

    static UiButton.Builder head(User user, String name) {
        return PERSON.icon(Material.PLAYER_HEAD, name).skin(user.id());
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
        app.windows.open(p, built);
    }
    void confirm(Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform) {
        confirm(p, label, subject, permission, back, perform, Component.text("请核对", ChestTitle.RED));
    }
    void confirm(Player p, String label, UiButton subject, String permission, Consumer<Player> back, Consumer<Player> perform,
                 Component status) {
        var menu = new Confirmation(app.skin.title(p, ChestTitle.of("⚠", label, status), 3), subject, back, this::home,
            who -> can(who, permission), who -> safe(who, () -> perform.accept(who)), back).menu();
        app.windows.open(p, menu);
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
        var origin = app.windows.origin(p);
        task.whenComplete((value, error) -> app.plugin.later(p, () -> safe(p, () -> {
            if (error != null)
                app.plugin.problem(p, error);
            else if (origin.getAsBoolean() && can(p, "use"))
                next.accept(value);
        })));
    }
    void done(Player p, CompletableFuture<Void> task, String text, Consumer<Player> back) {
        await(p, task, v -> {
            UiText.send(p, "市场", UiTone.SUCCESS, text);
            back.accept(p);
        });
    }

    // 112 条及以下在原窗口翻页。更大的列表按 28 条查询，仍只在同一对角落放可用导航。
    void sections(ChestMenu.Builder menu, Window<?> rows, BiConsumer<Player, Integer> select) {
        if (rows.total() <= Window.SIZE) return;
        int last = (rows.total() - 1) / 28;
        int page = rows.start() / 28;
        for (boolean forward : new boolean[] {false, true}) {
            int next = page + (forward ? 1 : -1);
            if (next < 0 || next > last) continue;
            int end = forward ? last : 0;
            menu.button(forward ? 53 : 45, pageButton(forward, page + 1, last + 1, next + 1,
                rows.start(), rows.start() + rows.items().size(), rows.total(),
                who -> select.accept(who, next * 28), who -> select.accept(who, end * 28)));
        }
    }

    static UiButton pageButton(boolean forward, int page, int pages, int target, int start, int end, int count,
                               Consumer<Player> turn, Consumer<Player> jump) {
        String hint = "前往第 " + target + " 页";
        return NAV.icon(forward ? Arrows.NEXT : Arrows.PREV, forward ? "下一页" : "上一页")
            .badge("[" + page + " / " + pages + " 页]")
            .field("展示范围", (start + 1) + " - " + end + " / 共 " + count + " 条")
            .on(UiClick.LEFT, hint, UiSound.PAGE, turn).on(UiClick.RIGHT, hint, UiSound.PAGE, turn)
            .on(UiClick.SHIFT_LEFT, forward ? "直达末页" : "直达首页", UiSound.PAGE, jump).build();
    }

    // 使用与前置相同的两枚方向头颅，不做在线皮肤查询。
    private static final class Arrows {
        static final ItemStack PREV = arrow("1dbeb0fbc5e6601fe504702caffdaac0e8ea19e11bcadfbee0d18c89f46bc1fd");
        static final ItemStack NEXT = arrow("eb9cecc21d670c1ff2778176225e2850e2ee2f7cf5413bb15667d98dbb3cf8b5");
        private static ItemStack arrow(String hash) {
            var raw = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + hash + "\"}}}";
            var bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var profile = org.bukkit.Bukkit.createProfileExact(java.util.UUID.nameUUIDFromBytes(bytes), null);
            profile.setProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures",
                java.util.Base64.getEncoder().encodeToString(bytes)));
            var item = new ItemStack(Material.PLAYER_HEAD);
            item.editMeta(org.bukkit.inventory.meta.SkullMeta.class, meta -> meta.setPlayerProfile(profile));
            return item;
        }
    }
}
