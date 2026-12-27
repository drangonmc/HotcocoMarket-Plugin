package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.bukkit.Material.*;
import static cn.hotcoco.market.MarketException.require;

/** 调价始终在玩家自己的窗口里修改草稿。只有后续单独的交易确认才操作物品或余额。 */
final class PriceEditor extends Menu {
    private static final int[] STEPS = {1, 10, 50};
    PriceEditor(Market app) { super(app); }

    void openAmount(Player p, String title, String permission, long start, long minimum,
                    Consumer<Player> back, BiConsumer<Player, Long> accept) {
        Rules r = rules();
        long min = Math.max(r.minimum(), minimum);
        require(min <= r.maximum(), "当前金额已超出允许范围。");
        new Session(title, permission, start, min, r.maximum(), r.coin().parse("1"), back, accept).show(p);
    }

    static long adjust(long value, int direction, int step, int factor, long unit, long min, long max) {
        long delta = Math.multiplyExact((long) step * factor, unit);
        if (direction > 0) return Math.clamp(value > max - delta ? max : value + delta, min, max);
        return Math.clamp(value - delta, min, max);
    }

    private final class Session {
        private final String title, permission;
        private final long min, max, unit;
        private final Consumer<Player> back;
        private final BiConsumer<Player, Long> accept;
        private long amount;
        private int factor = 1;

        Session(String title, String permission, long start, long min, long max, long unit,
                Consumer<Player> back, BiConsumer<Player, Long> accept) {
            this.title = title;
            this.permission = permission;
            this.min = min;
            this.max = max;
            this.unit = unit;
            this.amount = start == 0 ? 0 : Math.clamp(start, min, max);
            this.back = back;
            this.accept = accept;
        }

        void show(Player p) {
            var menu = child("¤", title, "金额草稿", back).rows(5)
                .guide(GuideBook.builder("调价说明", "金额草稿", "左红减价，右绿加价，中间切换倍率")
                    .field("允许范围", money(min) + " 至 " + money(max))
                    .field("精确输入", "点下方金锭填写小数")
                    .warning("价格按整份计算，确认金额不会直接扣款").build());
            controls(menu::button);
            open(p, menu, permission);
            announce(p);
        }

        private void announce(Player p) {
            ((Audience) p).sendActionBar(Component.text("当前总价  " + money(amount) + "    ×" + factor, UiTone.ACTIVE.color));
        }

        private void refresh(Player p) {
            var top = p.getOpenInventory().getTopInventory();
            controls((slot, button) -> top.setItem(slot, button.display()));
            announce(p);
        }

        private void controls(BiConsumer<Integer, UiButton> put) {
            for (int i = 0; i < STEPS.length; i++) {
                put.accept(19 + i, step(STEPS[i], -1));
                put.accept(23 + i, step(STEPS[i], 1));
            }
            Material coin = factor == 1 ? GOLD_NUGGET : factor == 10 ? GOLD_INGOT : GOLD_BLOCK;
            put.accept(22, UiButton.of(coin, "×", "倍率 ×" + factor)
                .field("当前总价", money(amount)).left("切换到 " + nextFactor() + " 倍", who -> {
                    factor = nextFactor();
                    refresh(who);
                }).build());
            put.accept(38, UiButton.of(GOLD_INGOT, "✎", "自定义金额")
                .field("当前总价", money(amount)).description("支持 " + rules().coin().decimals() + " 位小数")
                .left("输入准确金额", this::input).build());
            put.accept(42, UiButton.of(ENDER_EYE, "✓", "使用此金额", UiTone.SUCCESS)
                .field("整份总价", money(amount)).description("下一步仍需核对交易")
                .left("核对并采用金额", who -> safe(who, () -> {
                    check(amount);
                    accept.accept(who, amount);
                })).build());
        }

        private int nextFactor() { return factor == 1 ? 10 : factor == 10 ? 100 : 1; }

        private void input(Player p) {
            var coin = rules().coin();
            String initial = amount == 0 ? "" : BigDecimal.valueOf(amount, coin.decimals()).toPlainString();
            app.input.open(p, title, "amount", "金额（" + coin.name() + "）", initial, permission, this::show,
                (who, input) -> {
                    long value = rules().parse(input);
                    check(value);
                    amount = value;
                    show(who);
                });
        }

        private void check(long value) {
            require(value >= min && value <= max, "请填写 " + money(min) + " 至 " + money(max) + "。");
            rules().checkPrice(value);
        }

        private long target(int step, int direction) {
            if (direction < 0 && amount <= min) return amount;
            return adjust(amount, direction, step, factor, unit, min, max);
        }

        private UiButton step(int step, int direction) {
            boolean plus = direction > 0;
            var pane = new ItemStack(plus ? LIME_STAINED_GLASS_PANE : RED_STAINED_GLASS_PANE, step);
            long next = target(step, direction);
            String hint = next == amount ? (plus ? "已到上限" : "已到下限")
                : (plus ? "增加 " : "减少 ") + money(Math.abs(next - amount));
            return UiButton.of(pane, plus ? "+" : "−", step + " × " + factor, plus ? UiTone.SUCCESS : UiTone.DANGER)
                .field("调整后", money(next)).on(UiClick.LEFT, hint, UiSound.CHANGE, who -> {
                    // 框架保留首次绑定，必须从本次会话读取最新倍率和价格。
                    long value = target(step, direction);
                    if (amount == value) return;
                    amount = value;
                    refresh(who);
                }).build();
        }
    }
}
