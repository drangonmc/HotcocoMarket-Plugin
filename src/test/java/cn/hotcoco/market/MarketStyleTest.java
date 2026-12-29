package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static cn.hotcoco.market.MarketStyle.*;
import static cn.hotcoco.market.MarketStyle.Role.*;
import static org.junit.jupiter.api.Assertions.*;

class MarketStyleTest {
    private static Component title(UiButton button) {
        return MarketStyle.name(button.name(), caption(button.name()));
    }
    private static TextColor ink(Component root, String value) {
        if (root instanceof TextComponent part && part.content().strip().equals(value)) return part.color();
        for (var child : root.children()) {
            var color = ink(child, value);
            if (color != null) return color;
        }
        return null;
    }

    @Test void eachRoleKeepsItsOwnInkRegardlessOfLabel() {
        Map.ofEntries(
            Map.entry(NAV, 0x38BDF8), Map.entry(ACTION, 0x34D399), Map.entry(PRICE, 0xFBBF24),
            Map.entry(SHOP, 0xC084FC), Map.entry(SPECIAL, 0xF472B6), Map.entry(PERSON, 0x67E8F9),
            Map.entry(ARCHIVE, 0xF4F4F5), Map.entry(RISK, 0xFB7185), Map.entry(GOODS, 0xF4F4F5),
            Map.entry(AUCTION, 0xFBBF24), Map.entry(EXPIRING, 0xFB7185)
        ).forEach((role, rgb) -> {
            var button = role.icon(Material.PAPER, "返回主菜单").build();
            assertEquals(role, caption(button.name()).role());
            assertEquals(TextColor.color(rgb), title(button).color());
            assertEquals("返回主菜单", ItemNames.plain(title(button)));
        });
        assertEquals(TextColor.color(0xF59E0B), BRAND);
    }

    @Test void productKeepsQuantityAndNumberSeparate() {
        var item = GOODS.icon(Material.PAPER, "望远镜").badge("×64").badge("#1042").build();
        assertEquals("望远镜 ×64 #1042", ItemNames.plain(title(item)));
        assertEquals(VALUE, ink(title(item), "64"));
        assertEquals(DIM, ink(title(item), "#1042"));
    }

    @Test void playerTaxMoneyAndFreeUseSeparateColors() {
        var lines = lore(PRICE.icon(Material.GOLD_INGOT, "明细").field("卖家", "MarketAlice")
            .field("锁定税率", "5%").field("总价", money("250.00 金币")).field("费用", "免费").build());
        assertEquals(PERSON.ink, ink(lines.get(0), "MarketAlice"));
        assertEquals(MONEY, ink(lines.get(1), "5%"));
        assertEquals(MONEY, ink(lines.get(2), "250.00"));
        assertEquals(DIM, ink(lines.get(2), "金币"));
        assertEquals(GOOD, ink(lines.get(3), "免费"));
        assertEquals(LABEL, ink(lines.get(0), "卖家"));
    }

    @Test void timeChangesAtThirtyMinutesAndUnitsStayQuiet() {
        assertEquals(VALUE, ink(BrowseMenus.remaining(1_800_000), "30"));
        assertEquals(RISK.ink, ink(BrowseMenus.remaining(1_799_000), "29"));
        assertEquals(DIM, ink(BrowseMenus.remaining(1_799_000), "分钟"));
        assertEquals(RISK.ink, ink(BrowseMenus.remaining(3000), "3"));
        assertEquals(DIM, ink(BrowseMenus.remaining(3000), "秒"));
        assertEquals(RISK.ink, ink(BrowseMenus.remaining(0), "等待结算"));
    }

    @Test void searchAndDualHintsAreCompact() {
        var search = NAV.icon(Material.SPYGLASS, "搜索商品名").field("当前搜索条件", "无")
            .left("输入搜索关键词", p -> {}).build();
        assertEquals(List.of("当前搜索条件 无", "点击输入搜索关键词"),
            lore(search).stream().map(ItemNames::plain).toList());
        var history = ARCHIVE.icon(Material.BOOK, "交易记录").left("消费", p -> {}).right("售出", p -> {}).build();
        assertEquals(List.of("左键 消费", "右键 售出"), lore(history).stream().map(ItemNames::plain).toList());
        assertEquals(List.of("暂不可用 正在加紧更新中"), lore(SHOP.icon(Material.OAK_SIGN, "我的商铺")
            .locked("正在加紧更新中")).stream().map(ItemNames::plain).toList());
    }

    @Test void guideCommandAlsoUsesNeutralGray() {
        var book = GuideBook.builder("管理说明", "后台", "按需核对").command("/market audit").build();
        var lines = lore(book);
        assertTrue(lines.stream().anyMatch(line -> LABEL.equals(ink(line, "/market audit"))));
    }

    @Test void generatedControlsAndGuidesUseTheSamePalette() {
        var menu = new Confirmation(ChestTitle.of("!", "确认", "请核对"), PRICE.icon(Material.BOOK, "售价").build(),
            p -> {}, p -> {}, p -> true, p -> {}, p -> {}).menu();
        assertEquals(NAV.ink, title(menu.fixed().get(0)).color());
        assertEquals(ACTION.ink, title(menu.fixed().get(11)).color());
        assertEquals(RISK.ink, title(menu.fixed().get(15)).color());
        var guide = GuideBook.builder("管理说明", "市场", "核对价格").build();
        assertEquals(ARCHIVE.ink, title(guide).color());
    }
}
