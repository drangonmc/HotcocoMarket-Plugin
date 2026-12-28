package cn.hotcoco.market;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static cn.hotcoco.market.Model.*;

/** 只有这里移动原物，且只在所有者的实体线程。确认前后对照同一份主手快照。 */
final class InventoryBridge {
    private final HotcocoMarket plugin;
    private final Listings listings;
    InventoryBridge(HotcocoMarket plugin, Listings listings) {
        this.plugin = plugin;
        this.listings = listings;
    }

    CompletableFuture<Void> consign(Player p, ItemStack expected, Draft draft) {
        return listings.stage(draft).thenCompose(id -> {
            var transfer = onOwner(p, () -> takeFromHand(p, expected, draft));
            return transfer.thenCompose(moved -> listings.staged(id, moved)
                .thenRun(() -> MarketException.require(moved, "主手物品、权限或在线状态已变化，未上架。")));
        });
    }

    private boolean takeFromHand(Player p, ItemStack expected, Draft draft) {
        if (!p.isOnline() || p.isDead() || !Menu.can(p, "sell")) return false;
        if (draft.auction() && !Menu.can(p, "auction")) return false;
        var inventory = p.getInventory();
        int remaining = expected.getAmount() - draft.goods().quantity();
        if (remaining < 0 || !expected.equals(inventory.getItemInMainHand())) return false;
        inventory.setItemInMainHand(remaining == 0 ? null : expected.asQuantity(remaining));
        return true;
    }

    CompletableFuture<Void> supply(Player p, Lot lot, ItemStack sample) {
        ItemStack expected = p.getInventory().getItemInMainHand().clone();
        MarketException.require(Menu.can(p, "sell") && expected.isSimilar(sample)
            && expected.getAmount() >= lot.quantity() && sample.getAmount() == lot.quantity(),
            "主手需要与样品完全相同的物品，数量至少 " + lot.quantity() + " 个。");
        byte[] goods = expected.asQuantity(lot.quantity()).serializeAsBytes();
        return listings.reserveSupply(Menu.user(p), lot, goods).thenCompose(token ->
            onOwner(p, () -> {
                if (!p.isOnline() || p.isDead() || !Menu.can(p, "sell")
                    || !expected.equals(p.getInventory().getItemInMainHand())) return false;
                int remaining = expected.getAmount() - lot.quantity();
                p.getInventory().setItemInMainHand(remaining == 0 ? null : expected.asQuantity(remaining));
                return true;
            }).thenCompose(moved -> listings.supplied(lot.id(), token, moved)
                .thenRun(() -> MarketException.require(moved, "主手或权限已变化，未交货。"))));
    }

    CompletableFuture<Void> collect(Player p, Lot lot) {
        return listings.reserve(Menu.user(p), lot).thenCompose(move -> {
            var transfer = onOwner(p, () -> putInBackpack(p, lot, move.data()));
            return transfer.thenCompose(moved -> listings.delivered(move, moved)
                .thenRun(() -> MarketException.require(moved, "暂未领取，请留一个空背包格。物品仍在领取箱。")));
        });
    }

    private boolean putInBackpack(Player p, Lot lot, byte[] data) {
        if (!p.isOnline() || p.isDead() || !Menu.can(p, "use")) return false;
        var inventory = p.getInventory();
        int slot = inventory.firstEmpty();
        if (slot < 0 || slot >= 36) return false;
        ItemStack original = ItemStack.deserializeBytes(data);
        if (original.isEmpty() || original.getAmount() != lot.quantity()
            || !original.getType().name().equals(lot.material())) return false;
        inventory.setItem(slot, original);
        return true;
    }

    private CompletableFuture<Boolean> onOwner(Player p, Supplier<Boolean> transfer) {
        var result = new CompletableFuture<Boolean>();
        if (!plugin.active()) return CompletableFuture.completedFuture(false);
        boolean scheduled = p.getScheduler().execute(plugin, () -> {
            try {
                boolean moved = plugin.active() && transfer.get();
                // 仅在真实移动物品后请求核心保存该玩家，缩短背包回档的风险窗口。
                if (moved) p.saveData();
                result.complete(moved);
            } catch (RuntimeException ex) {
                // 不确定是否已交接，禁止自动补一份。重启后可用 audit 核对。
                plugin.report(ex);
                result.completeExceptionally(ex);
            }
        }, () -> result.complete(false), 1L);
        if (!scheduled) result.complete(false);
        return result;
    }
}
