package cn.hotcoco.market;

import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.util.List;

import static cn.hotcoco.market.Model.Category.*;
import static org.junit.jupiter.api.Assertions.*;

class MarketUiTest {
    @Test void localizedItemsAndPotionFamilies() {
        assertEquals(1658, ItemNames.size());
        assertEquals("望远镜", ItemNames.term("item.minecraft.spyglass"));
        assertEquals("橡木原木", ItemNames.term("block.minecraft.oak_log"));
        assertEquals("夜视药水", ItemNames.potionName("POTION", "night_vision"));
        assertEquals("夜视药水", ItemNames.potionName("POTION", "long_night_vision"));
        assertEquals("喷溅型夜视药水", ItemNames.potionName("SPLASH_POTION", "night_vision"));
        assertEquals("滞留型夜视药水", ItemNames.potionName("LINGERING_POTION", "night_vision"));
        assertEquals("夜视之箭", ItemNames.potionName("TIPPED_ARROW", "night_vision"));
        assertEquals("夜视", ItemNames.term("effect.minecraft.night_vision"));
    }

    @Test void localizedComponentsAndCustomNames() {
        assertEquals("星露酒", ItemNames.plain(Component.text("星露").append(Component.text("酒"))));
        assertEquals("夜视药水", ItemNames.plain(Component.translatable("item.minecraft.potion.effect.night_vision")));
        assertEquals("望远镜", ItemNames.plain(Component.translatable("item.minecraft.spyglass")));
    }

    @Test void categoriesAreUniqueAndOrdered() {
        assertEquals(List.of(BLOCK, GEAR, FOOD, MINERAL, MAGIC, REDSTONE, STORAGE),
            MarketFilters.GRID.stream().map(MarketFilters.Choice::type).toList());
        assertEquals(7, MarketFilters.GRID.stream().map(MarketFilters.Choice::symbol).distinct().count());
        assertEquals(MAGIC, ItemNames.classify("ENCHANTED_BOOK",false,false,false));
        assertEquals(MAGIC, ItemNames.classify("ENCHANTING_TABLE",false,false,true));
        assertEquals(REDSTONE, ItemNames.classify("REPEATER",false,false,true));
        assertEquals(TRAVEL, ItemNames.classify("CHEST_MINECART",false,false,false));
        assertEquals(TRAVEL, ItemNames.classify("POWERED_RAIL",false,false,true));
        assertEquals(STORAGE, ItemNames.classify("CYAN_SHULKER_BOX",false,false,true));
        assertEquals(STORAGE, ItemNames.classify("BUNDLE",false,false,false));
        assertEquals(GEAR, ItemNames.classify("SPYGLASS",false,false,false));
        assertEquals(MAGIC, ItemNames.classify("POTION",false,false,false));
    }

    @Test void pricesUseMinorUnitsAndCannotWrap() {
        assertEquals(100, PriceEditor.adjust(0, 1, 1, 1, 100, 1, 100000));
        assertEquals(2250, PriceEditor.adjust(1250, 1, 1, 10, 100, 1, 100000));
        assertEquals(1250, PriceEditor.adjust(2250, -1, 10, 1, 100, 1, 100000));
        assertEquals(1, PriceEditor.adjust(5, -1, 50, 100, 100, 1, 100000));
        assertEquals(1100, PriceEditor.adjust(1250, -1, 50, 1, 100, 1100, 100000));
        assertEquals(Long.MAX_VALUE, PriceEditor.adjust(Long.MAX_VALUE-10, 1, 50, 100, 1000000, 1, Long.MAX_VALUE));
    }

    @Test void shortcutDoesNotReparseInput() {
        assertArrayEquals(new String[]{"market"}, MarketShortcut.forward(new String[0]));
        assertArrayEquals(new String[]{"market","search","name with space","/help"},
            MarketShortcut.forward(new String[]{"search","name with space","/help"}));
    }
}
