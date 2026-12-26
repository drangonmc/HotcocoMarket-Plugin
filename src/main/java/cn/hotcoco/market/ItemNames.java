package cn.hotcoco.market;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

import static cn.hotcoco.market.Model.*;
import static java.util.Map.entry;

/** 名称用于检索和说明，完整物品数据由服务器独立序列化。 */
final class ItemNames {
    private ItemNames() {}
    private static final Map<String, String> PARTS = Map.ofEntries(entry("DIAMOND", "钻石"), entry("IRON", "铁"),
        entry("COPPER", "铜"), entry("GOLD", "金"), entry("GOLDEN", "金"), entry("EMERALD", "绿宝石"),
        entry("NETHERITE", "下界合金"), entry("LEATHER", "皮革"), entry("INGOT", "锭"), entry("NUGGET", "粒"),
        entry("ORE", "矿石"), entry("RAW", "粗"), entry("QUARTZ", "石英"), entry("BLOCK", "块"), entry("COAL", "煤炭"),
        entry("CHARCOAL", "木炭"), entry("REDSTONE", "红石"), entry("DUST", "粉"), entry("SWORD", "剑"),
        entry("AXE", "斧"), entry("PICKAXE", "镐"), entry("SHOVEL", "锹"), entry("HOE", "锄"), entry("BOOTS", "靴子"),
        entry("CHESTPLATE", "胸甲"), entry("HELMET", "头盔"), entry("LEGGINGS", "护腿"), entry("SHIELD", "盾牌"),
        entry("BOW", "弓"), entry("CROSSBOW", "弩"), entry("ARROW", "箭"), entry("TRIDENT", "三叉戟"),
        entry("MACE", "重锤"), entry("SPEAR", "矛"), entry("SHEARS", "剪刀"), entry("BUCKET", "桶"),
        entry("WATER", "水"), entry("LAVA", "熔岩"), entry("MILK", "奶"), entry("POTION", "药水"),
        entry("SPLASH", "喷溅型"), entry("LINGERING", "滞留型"), entry("WOODEN", "木"), entry("WOOD", "木"),
        entry("STONE", "石头"), entry("COBBLESTONE", "圆石"), entry("DIRT", "泥土"), entry("SAND", "沙子"),
        entry("GRAVEL", "沙砾"), entry("GLASS", "玻璃"), entry("OBSIDIAN", "黑曜石"), entry("BED", "床"),
        entry("CLAY", "黏土"), entry("BRICKS", "砖块"), entry("BRICK", "砖"), entry("LOG", "原木"),
        entry("PLANKS", "木板"), entry("STAIRS", "楼梯"), entry("SLAB", "台阶"), entry("LEAVES", "树叶"),
        entry("SAPLING", "树苗"), entry("FENCE", "栅栏"), entry("OAK", "橡木"), entry("SPRUCE", "云杉"),
        entry("BIRCH", "白桦"), entry("CHERRY", "樱花"), entry("DARK", "深色"), entry("JUNGLE", "丛林"),
        entry("ACACIA", "金合欢"), entry("MANGROVE", "红树"), entry("BAMBOO", "竹"), entry("STICK", "木棍"),
        entry("GRASS", "草"), entry("CHEST", "箱子"), entry("BARREL", "木桶"), entry("TORCH", "火把"),
        entry("LANTERN", "灯笼"), entry("FURNACE", "熔炉"), entry("ANVIL", "铁砧"), entry("BEACON", "信标"),
        entry("BOOK", "书"), entry("PAPER", "纸"), entry("BOOKSHELF", "书架"), entry("MAP", "地图"),
        entry("COMPASS", "指南针"), entry("CLOCK", "时钟"), entry("STRING", "线"), entry("BONE", "骨头"),
        entry("MEAL", "粉"), entry("HOPPER", "漏斗"), entry("PISTON", "活塞"), entry("TNT", "TNT炸药"),
        entry("WOOL", "羊毛"), entry("CARPET", "地毯"), entry("WHITE", "白色"), entry("BLACK", "黑色"),
        entry("BLUE", "蓝色"), entry("RED", "红色"), entry("YELLOW", "黄色"), entry("GREEN", "绿色"),
        entry("PINK", "粉色"), entry("PURPLE", "紫色"), entry("SHULKER", "潜影"), entry("BOX", "盒"),
        entry("BUNDLE", "收纳袋"), entry("BREAD", "面包"), entry("CAKE", "蛋糕"), entry("APPLE", "苹果"),
        entry("CARROT", "胡萝卜"), entry("POTATO", "马铃薯"), entry("WHEAT", "小麦"), entry("SEEDS", "种子"),
        entry("PUMPKIN", "南瓜"), entry("MELON", "西瓜"), entry("SLICE", "片"), entry("SUGAR", "糖"),
        entry("CANE", "甘蔗"), entry("COOKED", "熟"), entry("BAKED", "烤"), entry("BEEF", "牛肉"),
        entry("PORKCHOP", "猪排"), entry("CHICKEN", "鸡肉"), entry("MUTTON", "羊肉"), entry("COD", "鳕鱼"),
        entry("SALMON", "鲑鱼"), entry("EGG", "鸡蛋"), entry("HONEY", "蜂蜜"), entry("BOTTLE", "瓶"),
        entry("NETHER", "下界"), entry("WART", "疣"), entry("DYE", "染料"), entry("ROCKET", "火箭"));

    static String base(String material, Rules rules) {
        String local = rules.names().get(material);
        if (local != null) return local;
        StringBuilder label = new StringBuilder();
        for (var word : material.split("_")) label.append(PARTS.getOrDefault(word, word));
        return label.toString();
    }

    static String plain(Component text) {
        StringBuilder out = new StringBuilder();
        flatten(text, out, 0);
        return out.toString().replaceAll("[\\p{Cc}\\p{Cf}§]", "").strip();
    }
    private static void flatten(Component text, StringBuilder out, int depth) {
        if (text == null || depth > 12 || out.length() >= 64) return;
        if (text instanceof TextComponent literal) {
            String s = literal.content();
            out.append(s, 0, s.offsetByCodePoints(0, Math.min(32, s.codePointCount(0, s.length()))));
        }
        for (var child : text.children()) flatten(child, out, depth + 1);
    }

    static String name(ItemStack item, Rules rules) {
        var meta = item.getItemMeta();
        String text = plain(meta.hasCustomName() ? meta.customName() : meta.itemName());
        return text.isBlank()
            ? base(item.getType().name(), rules)
            : text.substring(0, text.offsetByCodePoints(0, Math.min(32, text.codePointCount(0, text.length()))));
    }

    static Goods goods(ItemStack stack, int amount, Rules rules) {
        var sample = stack.asQuantity(amount);
        String material = stack.getType().name();
        String title = name(stack, rules);
        String words = material + " " + material.replace('_', ' ') + " " + title + " " + base(material, rules);
        return new Goods(
            material, title, MarketException.fold(words), category(stack.getType()), amount, sample.serializeAsBytes());
    }

    static Category category(Material type) {
        String key = type.name();
        if (key.contains("POTION") || key.contains("ENCHANT")
            || key.matches(".*(TOTEM_OF_UNDYING|EXPERIENCE_BOTTLE|NETHER_WART)"))
            return Category.MAGIC;
        if (type.isEdible() || key.endsWith("SEEDS") || key.equals("WHEAT") || key.equals("SUGAR_CANE"))
            return Category.FOOD;
        if (type.getMaxDurability() > 0 || key.endsWith("ARROW")) return Category.GEAR;
        if (key.matches(".*(INGOT|ORE|DIAMOND|EMERALD|COAL|LAPIS_LAZULI|REDSTONE|NUGGET|SCRAP|QUARTZ|SHARD|DEBRIS)")
            || key.startsWith("RAW_"))
            return Category.MINERAL;
        return type.isBlock() ? Category.BLOCK : Category.OTHER;
    }
}
