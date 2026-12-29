package cn.hotcoco.market;

import cn.hotcoco.api.ui.UiButton;
import static cn.hotcoco.market.MarketStyle.Role.*;
import io.papermc.paper.datacomponent.DataComponentType;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.potion.PotionEffect;

import java.util.*;

import static io.papermc.paper.datacomponent.DataComponentTypes.*;

/** 只复制对买家有用的显示属性。绝不把容器内容、持久化标签、书页或插件私有数据作为展示物发给浏览者。 */
final class ItemPresentation {
    private ItemPresentation() {}
    private static final int LIMIT = 8192;
    private static final Set<DataComponentType> VISIBLE = Set.of(
        ITEM_MODEL, CUSTOM_MODEL_DATA, RARITY, DAMAGE, MAX_DAMAGE, UNBREAKABLE, TRIM, DYED_COLOR,
        BANNER_PATTERNS, POTION_CONTENTS, POTION_DURATION_SCALE, ENCHANTMENTS, STORED_ENCHANTMENTS,
        ATTRIBUTE_MODIFIERS, ENCHANTMENT_GLINT_OVERRIDE, FIREWORK_EXPLOSION, FIREWORKS,
        JUKEBOX_PLAYABLE, OMINOUS_BOTTLE_AMPLIFIER, TOOLTIP_STYLE, INSTRUMENT);

    private static List<String> notes(ItemStack item, int count) {
        var lines = item.lore();
        if (lines == null) return List.of();
        return lines.stream().limit(count).map(ItemNames::plain).filter(s -> !s.isBlank()).toList();
    }

    static String keywords(ItemStack item) {
        var words = new StringJoiner(" ");
        var contents = item.getData(POTION_CONTENTS);
        if (contents != null) {
            if (contents.potion() != null) words.add(contents.potion().getKey().getKey());
            contents.allEffects().forEach(effect -> words.add(effectName(effect)));
        }
        var meta = item.getItemMeta();
        var enchants = meta instanceof EnchantmentStorageMeta book ? book.getStoredEnchants() : meta.getEnchants();
        enchants.keySet().forEach(enchantment -> words.add(ItemNames.term("enchantment.minecraft." + enchantment.getKey().getKey())));
        var model = item.getData(ITEM_MODEL);
        if (model != null && item.isDataOverridden(ITEM_MODEL)) words.add(model.asString());
        notes(item, 2).forEach(words::add);
        return words.toString();
    }

    static byte[] snapshot(ItemStack item) {
        if (!item.hasItemMeta() && !item.isDataOverridden(POTION_CONTENTS)) return null;
        var display = copyForDisplay(item);
        if (!display.hasItemMeta()) return null;
        byte[] bytes = display.serializeAsBytes();
        if (bytes.length <= LIMIT) return bytes;
        // 极端物品仍保留材质、药水和外观，完整原物只用于最终交接。
        var compact = new ItemStack(item.getType());
        compact.copyDataFrom(item, t -> t == ITEM_MODEL || t == POTION_CONTENTS || t == POTION_DURATION_SCALE);
        bytes = compact.serializeAsBytes();
        return bytes.length <= LIMIT ? bytes : null;
    }

    private static ItemStack copyForDisplay(ItemStack item) {
        var display = new ItemStack(item.getType());
        display.copyDataFrom(item, VISIBLE::contains);
        var lines = notes(item, 5);
        if (!lines.isEmpty()) display.lore(lines.stream().<Component>map(Component::text).toList());
        return display;
    }

    static ItemStack preview(String material, byte[] bytes) {
        if (bytes != null) {
            try {
                var item = ItemStack.deserializeBytes(bytes);
                if (item.getType().name().equals(material)) return item;
            } catch (RuntimeException invalid) {
                // 展示缓存异常不应阻止领取。真实物品另行读取和核对。
            }
        }
        return new ItemStack(Material.valueOf(material));
    }

    static UiButton.Builder fromOriginal(ItemStack source, Rules rules, String id, String title, int quantity) {
        return button(copyForDisplay(source), rules, id, title, quantity, true, GOODS, "");
    }

    static UiButton.Builder product(ItemStack preview, Rules rules, Model.Lot lot, MarketStyle.Role role) {
        return button(preview, rules, "#" + lot.id(), lot.title(), lot.quantity(), false, role, lot.mode().title + " · ");
    }

    static UiButton.Builder button(ItemStack preview, Rules rules, String id, String title, int quantity,
                                   boolean detail, MarketStyle.Role role, String prefix) {
        var shown = preview.asQuantity(Math.clamp(quantity, 1, preview.getMaxStackSize()));
        String actual = ItemNames.actual(preview, rules);
        boolean custom = !actual.equals(title);
        if (role == GOODS && (custom || preview.getData(RARITY) == org.bukkit.inventory.ItemRarity.EPIC))
            role = SPECIAL;
        var button = role.icon(shown, prefix + title).badge("×" + quantity);
        if (!id.isBlank()) button.badge(id);
        if (custom) button.field("实际物品", actual);
        var potion = preview.getData(POTION_CONTENTS);
        if (potion != null) {
            float scale = preview.getDataOrDefault(POTION_DURATION_SCALE, 1f);
            potion.allEffects().stream().limit(detail ? 8 : 3).forEach(effect -> {
                String text = effectName(effect) + " " + (effect.getAmplifier() + 1) + " 级";
                if (!effect.getType().isInstant()) {
                    int seconds = Math.max(1, (int) (effect.getDuration() * scale / 20));
                    text += effect.isInfinite() ? " · 无限" : " · " + seconds / 60 + "分" + seconds % 60 + "秒";
                }
                button.field("效果", text);
            });
        }
        var meta = preview.getItemMeta();
        if (meta instanceof Damageable wear && wear.hasDamage()) button.field("已损耗", String.valueOf(wear.getDamage()));
        // 附魔、属性、染色、药水色、盔甲纹饰交由原版组件显示，避免按材质重新构造后丢失。
        notes(preview, detail ? 5 : 2).forEach(s -> button.field("原说明", s));
        return button;
    }

    private static String effectName(PotionEffect effect) {
        String name = ItemNames.term("effect.minecraft." + effect.getType().getKey().getKey());
        return name.isBlank() ? "自定义效果" : name;
    }
}
