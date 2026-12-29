package cn.hotcoco.market;

import cn.hotcoco.api.ui.UiButton;
import cn.hotcoco.api.ui.UiText;
import cn.hotcoco.api.ui.UiTone;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.regex.Pattern;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextColor.color;
import static net.kyori.adventure.text.format.TextDecoration.*;

/** 只对市场展示副本应用配色。职责由建按钮的一方明确给出，玩家起的名字不参与功能判断。 */
final class MarketStyle {
    private MarketStyle() {}

    static final long NEAR_END = 30 * 60_000L;
    static final TextColor BRAND = color(0xF59E0B), MONEY = color(0xFDE047), GOOD = color(0x4ADE80),
        WARN = color(0xFB923C), LABEL = color(0xA1A1AA), DIM = color(0x71717A), VALUE = color(0xF4F4F5);

    // 前置 0.6 要求传入符号和名称。用固定符号标记职责，显示时只保留有实际含义的加减号。
    enum Role {
        NAV("→", 0x38BDF8), ACTION("✓", 0x34D399), PRICE("¤", 0xFBBF24),
        SHOP("◇", 0xC084FC), SPECIAL("◆", 0xF472B6), PERSON("☺", 0x67E8F9),
        ARCHIVE("≡", 0xF4F4F5), RISK("!", 0xFB7185),
        GOODS("□", 0xF4F4F5), AUCTION("◷", 0xFBBF24), EXPIRING("⌛", 0xFB7185);

        final String symbol;
        final TextColor ink;
        Role(String symbol, int rgb) { this.symbol = symbol; ink = color(rgb); }

        UiButton.Builder icon(Material material, String title) {
            return UiButton.of(material, symbol, title);
        }
        UiButton.Builder icon(ItemStack item, String title) {
            return UiButton.of(item, symbol, title, UiTone.MUTED);
        }
        boolean product() { return this == GOODS || this == SPECIAL || this == AUCTION || this == EXPIRING; }
    }

    private static final Map<String,Role> ROLES = new HashMap<>();
    static { for (var role : Role.values()) ROLES.put(role.symbol, role); }

    record Caption(Role role, String title) {}

    static Caption caption(Component source) {
        String raw = ((TextComponent) source).content();
        int split = raw.indexOf(' ');
        String label = raw.substring(split + 1);
        Role role = split < 0 ? null : ROLES.get(raw.substring(0, split));
        // 前置生成的返回键、确认框和说明书，兼容其原有符号。
        if (role == null) role = switch (label) {
            case "返回主菜单", "返回主界面", "返回上一级", "上一页", "下一页" -> Role.NAV;
            case "确认执行" -> Role.ACTION;
            case "取消操作" -> Role.RISK;
            default -> Role.ARCHIVE;
        };
        return new Caption(role, label);
    }

    static Component name(Component original, Caption caption) {
        Component result = text(caption.title(), caption.role.ink).decorate(BOLD).decoration(ITALIC, false);
        for (var part : original.children()) {
            if (!(part instanceof TextComponent badge)) continue;
            String s = badge.content();
            if (s.startsWith(" (") || s.startsWith(" [") || s.startsWith(" 待领取")) {
                result = result.append(number(s, GOOD.equals(badge.color()) ? GOOD : VALUE).decoration(BOLD, false));
                continue;
            }
            Component suffix = s.startsWith(" ×") ? text(" ×", DIM).append(text(s.substring(2), VALUE))
                : text(s, GOOD.equals(badge.color()) ? GOOD : DIM);
            result = result.append(suffix.decoration(BOLD, false));
        }
        return result;
    }

    static Component money(String formatted) {
        int split = formatted.lastIndexOf(' ');
        return split < 0 ? text(formatted, MONEY)
            : text(formatted.substring(0, split), MONEY).append(text(formatted.substring(split), DIM));
    }

    private static final Pattern UNITS = Pattern.compile("(?<=\\d) ?(?:分钟|小时|秒|分|天|笔|份|个|人|类|条|级|页|倍)|[（）()\\[\\]]|#\\d+");
    static Component number(String value, TextColor ink) {
        var matcher = UNITS.matcher(value);
        if (!matcher.find()) return text(value, ink);
        var out = Component.text();
        int end = 0;
        do {
            if (matcher.start() > end) out.append(text(value.substring(end, matcher.start()), ink));
            out.append(text(matcher.group(), DIM));
            end = matcher.end();
        } while (matcher.find());
        if (end < value.length()) out.append(text(value.substring(end), ink));
        return out.build();
    }

    static Component remaining(String duration, long millis) {
        return number(duration, millis < NEAR_END ? Role.RISK.ink : VALUE);
    }

    private static Component value(String label, Component original) {
        // 已标注类型的值（钱、时限、税率等）原样保留。这里只处理前置的普通字符串字段。
        if (UiText.NOTE.equals(original.color())) return original.color(LABEL);
        if (!UiText.VALUE.equals(original.color()) || !original.children().isEmpty() || !(original instanceof TextComponent part))
            return original;
        String s = part.content();
        return switch (label) {
            case "卖家", "买家", "收购人", "领先者", "商家" -> text(s, s.equals("暂无") ? DIM : Role.PERSON.ink);
            case "锁定税率", "成交税率" -> text(s, MONEY);
            case "费用" -> text(s, s.equals("免费") ? GOOD : MONEY);
            case "编号" -> text(s, DIM);
            case "待核对", "待补款", "已损耗" -> number(s, s.startsWith("0 ") ? GOOD : WARN);
            case "待领取" -> number(s, s.startsWith("0 ") ? VALUE : GOOD);
            case "效果" -> number(s, Role.SHOP.ink);
            case "实际物品", "当前搜索条件" -> text(s, VALUE);
            case "原说明", "店铺简介" -> text(s, LABEL);
            case "交易类型", "方式", "当前类型" -> text(s, switch (s) {
                case "限时拍卖" -> Role.PRICE.ink;
                case "定点收购" -> Role.SHOP.ink;
                default -> Role.ACTION.ink;
            });
            default -> number(s, VALUE);
        };
    }

    /** 保留说明段落，去掉前置在每个操作前添加的整行空白和装饰性竖线。 */
    static List<Component> lore(UiButton button) {
        var out = new ArrayList<Component>(button.lore().size());
        for (var row : button.lore()) {
            if (!(row instanceof TextComponent line)) { out.add(row); continue; }
            String s = line.content();
            var parts = line.children();
            Component rendered;
            if (s.isBlank() && parts.isEmpty()) continue;
            if (s.endsWith("  ") && !parts.isEmpty() && UiText.LABEL.equals(line.color())) {
                String label = s.stripTrailing();
                rendered = number(label, LABEL).append(text(" ")).append(value(label, parts.getFirst()));
                for (int i = 1; i < parts.size(); i++) rendered = rendered.append(parts.get(i).color(DIM));
            } else if (s.equals("点击") && parts.size() == 1) {
                rendered = text("点击", Role.ACTION.ink).append(parts.getFirst().color(VALUE));
            } else if (s.isEmpty() && parts.size() == 4 && parts.get(1) instanceof TextComponent key) {
                rendered = text(key.content(), key.content().contains("左") ? Role.ACTION.ink : Role.SHOP.ink)
                    .append(parts.getLast().color(VALUE));
            } else if (s.startsWith("▍ 暂不可用 ▸ ")) {
                rendered = text("暂不可用 ", WARN).append(text(s.substring("▍ 暂不可用 ▸ ".length()), LABEL));
            } else if (s.startsWith("⚠ ") && line.hasDecoration(BOLD)) {
                rendered = text(s.substring(2), WARN);
            } else if (line.hasDecoration(BOLD) && s.startsWith("✦ ")) {
                rendered = name(line, caption(line));
            } else if (UiText.NOTE.equals(line.color())) {
                rendered = line.color(LABEL);
            } else rendered = line;
            out.add(rendered.decoration(ITALIC, false));
        }
        return out;
    }
}
