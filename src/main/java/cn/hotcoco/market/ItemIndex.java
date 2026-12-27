package cn.hotcoco.market;

import cn.hotcoco.api.sql.SqlSession;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;

import static cn.hotcoco.market.Model.*;

/**
 * 老订单不改原表，另存中文搜索词和安全预览。分批处理，已完成的批次重启后跳过。
 * 一次只在全局调度器解码少量独立物品，SQL 工作线程只接触字节和文本。
 */
final class ItemIndex {
    private final HotcocoMarket plugin;
    private final MarketDb db;

    ItemIndex(HotcocoMarket plugin, MarketDb db) {
        this.plugin = plugin;
        this.db = db;
    }

    static void insert(MarketDb db, SqlSession tx, long id, Card card) throws SQLException {
        tx.update("INSERT INTO " + db.cards + " (id,title,keywords,category,preview) VALUES (?,?,?,?,?)",
            id, card.title(), card.keywords(), card.category().name(), card.preview());
    }

    private record Old(long id, String material, String title, byte[] bytes) {}

    CompletableFuture<Integer> refresh(boolean history) {
        var done = new CompletableFuture<Integer>();
        read(history, 0, 0, done);
        return done;
    }

    private void read(boolean history, long cursor, int total, CompletableFuture<Integer> done) {
        if (!plugin.active()) { done.cancel(false); return; }
        String state = history ? " IS NULL" : " IS NOT NULL";
        db.sql.query("SELECT l.id,l.material,l.title,l.payload FROM " + db.lots + " l LEFT JOIN " + db.cards
                + " c ON c.id=l.id WHERE l.id>? AND c.id IS NULL AND l.payload" + state
                + " ORDER BY l.id LIMIT " + (history ? 64 : 6),
            r -> new Old(r.getLong(1), r.getString(2), r.getString(3), r.getBytes(4)), cursor)
            .whenComplete((batch, error) -> {
                if (error != null) { done.completeExceptionally(error); return; }
                if (batch.isEmpty()) { done.complete(total); return; }
                if (!plugin.active()) { done.cancel(false); return; }
                plugin.getServer().getGlobalRegionScheduler().execute(plugin, () -> {
                    try {
                        var cards = new LinkedHashMap<Long, Card>();
                        for (Old old : batch) {
                            try { cards.put(old.id(), describe(old)); }
                            catch (RuntimeException bad) {
                                plugin.getLogger().warning("商品 #" + old.id() + " 的展示信息无法解析，保留原物与旧记录。");
                            }
                        }
                        db.write((tx, seq) -> {
                            for (var row : cards.entrySet()) insert(db, tx, row.getKey(), row.getValue());
                            return cards.size();
                        }).whenComplete((count, failure) -> {
                            if (failure != null) done.completeExceptionally(failure);
                            else read(history, batch.getLast().id(), total + count, done);
                        });
                    } catch (RuntimeException problem) { done.completeExceptionally(problem); }
                });
            });
    }

    private Card describe(Old old) {
        if (old.bytes != null) return ItemNames.describe(ItemStack.deserializeBytes(old.bytes), db.rules);
        // 已领取的旧订单不再持有原物，不能凭空推测药效。保留历史自定义名称。
        String base = ItemNames.base(old.material, db.rules);
        // 旧版的英文漏译来自相应材质的单词。不要把 VIP、CE 等玩家命名误判为材质名。
        boolean untranslated = old.title.equals(old.material) || Arrays.stream(old.material.split("_"))
            .anyMatch(word -> word.length() >= 3 && old.title.contains(word) && !base.contains(word));
        String title = untranslated ? base : old.title;
        String keywords = MarketException.fold(old.material + " " + base + " " + old.title);
        return new Card(title, ItemNames.limit(keywords, 480), ItemNames.category(Material.valueOf(old.material)), null);
    }
}
