package cn.hotcoco.market;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import static cn.hotcoco.market.Model.*;
import static io.papermc.paper.datacomponent.DataComponentTypes.*;

/** 名称和搜索词只供展示。钱包结算与背包交接只识别商品编号和寄存原件。 */
final class ItemNames {
    private ItemNames() {}

    private static final Map<String, String> MATERIALS = vocabulary("material-names.tsv");
    private static final Map<String, String> TERMS = vocabulary("item-terms.tsv");
    private static final Pattern UNSAFE = Pattern.compile("[\\p{Cc}\\p{Cf}§]");

    private static Map<String, String> vocabulary(String file) {
        var words = new HashMap<String, String>();
        try (var stream = ItemNames.class.getResourceAsStream("/" + file);
             var input = new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream, file), StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null;) {
                int split = line.indexOf('\t');
                if (split <= 0 || split == line.length() - 1 || words.put(line.substring(0, split), line.substring(split + 1)) != null)
                    throw new IllegalStateException("物品词表有误 " + file);
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return Map.copyOf(words);
    }

    static int size() { return MATERIALS.size(); }

    static String base(String material, Rules rules) {
        return rules.names().getOrDefault(material, MATERIALS.getOrDefault(material, "特殊物品"));
    }

    static String term(String key) {
        if (TERMS.containsKey(key)) return TERMS.get(key);
        if (key.startsWith("item.minecraft.") || key.startsWith("block.minecraft.")) {
            return MATERIALS.getOrDefault(key.substring(key.indexOf("minecraft.") + 10).toUpperCase(Locale.ROOT), "");
        }
        return "";
    }

    static String plain(Component text) {
        var out = new StringBuilder();
        flatten(text, out, 0);
        return limit(UNSAFE.matcher(out).replaceAll("").strip(), 80);
    }

    private static void flatten(Component text, StringBuilder out, int depth) {
        if (text == null || depth > 12 || out.length() >= 160) return;
        if (text instanceof TextComponent literal) out.append(limit(literal.content(), 80));
        else if (text instanceof TranslatableComponent translated) {
            String word = term(translated.key());
            if (word.isEmpty() && translated.fallback() != null) word = translated.fallback();
            out.append(word);
        }
        for (var child : text.children()) flatten(child, out, depth + 1);
    }

    static String limit(String value, int max) {
        return value.length() <= max ? value :
            value.substring(0, value.offsetByCodePoints(0, Math.min(max, value.codePointCount(0, value.length()))));
    }

    static String potionName(String material, String potion) {
        String suffix = potion.replaceFirst("^(long|strong)_", "");
        return term("item.minecraft." + material.toLowerCase(Locale.ROOT) + ".effect." + suffix);
    }

    /** 即使铁砧改过名，也单列原药水或真实基础材质。 */
    static String actual(ItemStack stack, Rules rules) {
        String material = stack.getType().name();
        var potion = stack.getData(POTION_CONTENTS);
        if (potion != null && potion.potion() != null) {
            String name = potionName(material, potion.potion().getKey().getKey());
            if (!name.isEmpty()) return name;
        }
        return MATERIALS.getOrDefault(material, base(material, rules));
    }

    static String name(ItemStack stack, Rules rules) {
        String custom = plain(stack.getData(CUSTOM_NAME));
        if (!custom.isBlank()) return limit(custom, 48);
        if (stack.isDataOverridden(ITEM_NAME)) {
            String title = plain(stack.getData(ITEM_NAME));
            if (!title.isBlank()) return limit(title, 48);
        }
        var model = stack.getData(ITEM_MODEL);
        if (model != null && !model.namespace().equals("minecraft")) {
            String label = rules.names().get(model.asString().toUpperCase(Locale.ROOT));
            if (label != null) return label;
        }
        String label = actual(stack, rules);
        if (stack.hasData(POTION_CONTENTS) && !label.equals(MATERIALS.get(stack.getType().name()))) return label;
        String configured = rules.names().get(stack.getType().name());
        if (configured != null) return configured;
        String effective = plain(stack.effectiveName());
        return effective.isBlank() ? label : limit(effective, 48);
    }

    static Goods goods(ItemStack stack, int amount, Rules rules) {
        var sample = stack.asQuantity(amount);
        String material = stack.getType().name();
        var card = describe(sample, rules);
        return new Goods(material, card.title(), card.keywords(), card.category(), amount, sample.serializeAsBytes(),
            card.preview());
    }

    static Card describe(ItemStack stack, Rules rules) {
        String material = stack.getType().name();
        String title = name(stack, rules);
        String words = material + " " + material.replace('_', ' ') + " " + title + " " + actual(stack, rules)
            + " " + base(material, rules) + " " + ItemPresentation.keywords(stack);
        return new Card(title, limit(MarketException.fold(words), 480), stack.getEnchantments().isEmpty() ? category(stack.getType()) : Category.MAGIC,
            ItemPresentation.snapshot(stack));
    }

    static Category category(Material type) {
        return classify(type.name(), type.isEdible(), type.getMaxDurability() > 0, type.isBlock());
    }

    static Category classify(String key, boolean edible, boolean tool, boolean block) {
        if (key.endsWith("MINECART") || key.endsWith("_BOAT") || key.endsWith("_RAFT") || key.endsWith("RAIL")
            || Set.of("ELYTRA", "SADDLE", "CARROT_ON_A_STICK", "WARPED_FUNGUS_ON_A_STICK", "FIREWORK_ROCKET",
                "LEAD", "MINECART").contains(key)) return Category.TRAVEL;
        if (key.endsWith("SHULKER_BOX") || key.endsWith("BUNDLE")
            || Set.of("CHEST","ENDER_CHEST","TRAPPED_CHEST","BARREL","DECORATED_POT","CHISELED_BOOKSHELF").contains(key))
            return Category.STORAGE;
        if (key.startsWith("REDSTONE") || key.endsWith("_BUTTON") || key.endsWith("_PRESSURE_PLATE")
            || key.endsWith("_TRAPDOOR") || key.endsWith("_DOOR") || key.endsWith("_FENCE_GATE")
            || Set.of("STICKY_PISTON","PISTON","SLIME_BLOCK","HONEY_BLOCK","OBSERVER","LEVER","REPEATER","COMPARATOR",
                "HOPPER","DISPENSER","DROPPER","TRIPWIRE_HOOK","DAYLIGHT_DETECTOR","TARGET","NOTE_BLOCK","TNT",
                "CRAFTER","SCULK_SENSOR","CALIBRATED_SCULK_SENSOR","LIGHTNING_ROD","COPPER_BULB").contains(key)
            || key.endsWith("_COPPER_BULB")) return Category.REDSTONE;
        if (key.equals("ENCHANTED_GOLDEN_APPLE")) return Category.FOOD;
        if (key.equals("ANVIL") || key.endsWith("_ANVIL") || key.equals("GRINDSTONE") || key.equals("LAPIS_LAZULI")) return Category.MAGIC;
        if (key.contains("POTION") || key.contains("ENCHANT") || Set.of("TIPPED_ARROW","TOTEM_OF_UNDYING",
            "EXPERIENCE_BOTTLE","NETHER_WART","BREWING_STAND","OMINOUS_BOTTLE").contains(key)) return Category.MAGIC;
        if (edible || key.endsWith("SEEDS") || key.equals("WHEAT") || key.equals("SUGAR_CANE")) return Category.FOOD;
        if (tool || key.endsWith("ARROW") || key.equals("SPYGLASS") || key.equals("COMPASS") || key.equals("CLOCK"))
            return Category.GEAR;
        if (key.matches(".*(INGOT|_ORE|DIAMOND|EMERALD|COAL|LAPIS_LAZULI|NUGGET|SCRAP|QUARTZ|SHARD|DEBRIS)")
            || key.startsWith("RAW_")) return Category.MINERAL;
        return block ? Category.BLOCK : Category.OTHER;
    }
}
