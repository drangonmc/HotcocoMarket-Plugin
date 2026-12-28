package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;

/** 搜索继续用前置。金额、签名和数值使用独立字段，一次性回调只修改草稿或打开确认。 */
final class MarketInput implements Listener {
    private final HotcocoMarket plugin;
    private final Map<UUID, Request> pending = new ConcurrentHashMap<>();

    private record Request(UUID token, String field, String permission, Consumer<Player> cancel,
                           BiConsumer<Player, String> submit) {
        Key key(boolean apply) {
            return Key.key("hotcoco_market", field + "/" + token + (apply ? "/apply" : "/back"));
        }
        ActionButton button(boolean apply, String label) {
            return ActionButton.builder(Component.text(label)).width(110)
                .action(DialogAction.customClick(key(apply), null)).build();
        }
    }

    MarketInput(HotcocoMarket plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    void open(Player p, String title, String field, String label, String value, String permission,
              Consumer<Player> back, BiConsumer<Player, String> submit) {
        if (!Menu.can(p, permission)) return;
        var request = new Request(UUID.randomUUID(), field, permission, back, submit);
        var input = DialogInput.text(field, Component.text(label)).initial(value).maxLength(64).width(238).build();
        var base = DialogBase.builder(Component.text(title)).pause(false).canCloseWithEscape(true)
            .inputs(List.of(input)).afterAction(DialogBase.DialogAfterAction.CLOSE).build();
        Dialog form = Dialog.create(factory -> factory.empty().base(base)
            .type(DialogType.confirmation(request.button(true, field.equals("amount") ? "确认金额" : field.equals("quantity") ? "确认数量" : "确定"),
                request.button(false, "返回"))));
        p.closeInventory();
        UUID id = p.getUniqueId();
        pending.put(id, request);
        ((Audience) p).showDialog(form);
        UUID token = request.token();
        p.getScheduler().runDelayed(plugin, task -> pending.computeIfPresent(id,
            (k, current) -> current.token().equals(token) ? null : current), null, 1200L);
    }

    @EventHandler public void reply(PlayerCustomClickEvent event) {
        if (!event.getIdentifier().namespace().equals("hotcoco_market")
            || !(event.getCommonConnection() instanceof PlayerGameConnection game)) return;
        Player p = game.getPlayer();
        UUID id = p.getUniqueId();
        Request request = pending.get(id);
        if (request == null) return;
        boolean apply = event.getIdentifier().equals(request.key(true));
        if (!apply && !event.getIdentifier().equals(request.key(false))) return;
        if (!pending.remove(id, request)) return;
        var response = event.getDialogResponseView();
        String input = apply && response != null ? response.getText(request.field()) : null;
        plugin.later(p, () -> {
            if (!Menu.can(p, request.permission())) return;
            if (input == null) { request.cancel().accept(p); return; }
            try {
                MarketException.require(input.length() <= 64 && input.codePoints().noneMatch(Character::isISOControl),
                    "请填写不超过 64 字的单行内容。");
                request.submit().accept(p, input.strip());
            } catch (MarketException invalid) {
                UiText.send(p, "市场", UiTone.WARNING, invalid.getMessage());
                request.cancel().accept(p);
            }
        });
    }

    @EventHandler public void quit(PlayerQuitEvent event) { pending.remove(event.getPlayer().getUniqueId()); }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void opened(InventoryOpenEvent event) { pending.remove(event.getPlayer().getUniqueId()); }
    void clear(Player p) { pending.remove(p.getUniqueId()); }
}
