package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.function.Consumer;

import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

/** 竞价以当前最高价为基准。界面只编辑加价额，服务端再按实际收到确认的时间校验。 */
final class AuctionMenu extends Menu {
    AuctionMenu(Market app) { super(app); }

    static int[] steps(boolean late) {
        return late ? new int[]{100, 500, 1000} : new int[]{1, 10, 100};
    }

    void show(Player p, Lot shown, ItemStack item, Consumer<Player> back) {
        await(p, app.catalog.detail(shown), current -> {
            var lot = current.lot();
            require(lot.auction() && !lot.mine(user(p)), "不能对这件商品出价。");
            require(lot.bidder() == null || !lot.bidder().id().equals(p.getUniqueId()), "你已经是最高出价者。");
            new Session(lot, item, back).render(p, 0);
        });
    }

    private final class Session {
        final Lot lot;
        final ItemStack item;
        final Consumer<Player> back;

        Session(Lot lot, ItemStack item, Consumer<Player> back) {
            this.lot = lot;
            this.item = item;
            this.back = back;
        }

        private long renderId;

        private long floor(long now) { return lot.increment(now, rules()); }

        private void render(Player p, long draft) {
            long now = app.db.clock.millis();
            require(lot.ends() > now, "拍卖已结束，请刷新。");
            long minimum = floor(now);
            long max = rules().maximum() - lot.price();
            require(max >= minimum, "没有可用的出价额度。");
            long delta = Math.clamp(draft, minimum, max);
            long total = lot.price() + delta;
            boolean late = lot.lastMinute(now);
            var menu = ChestMenu.child(app.skin.title(p, ChestTitle.of("⚡", "拟出价", titleGold(total)), 5), back, AuctionMenu.this::home).rows(5)
                .button(4, ItemPresentation.fromOriginal(item, rules(), "⚡", lot.title(), lot.quantity())
                    .field("当前最高价", gold(lot.price())).field("领先者", lot.bidder() == null ? "暂无" : lot.bidder().name())
                    .field("本次最少加价", gold(minimum)).build())
                .guide(GuideBook.builder("竞拍说明", "防偷拍", "左侧回退草稿，右侧增加出价")
                    .warning("最后一分钟至少加 100 金币，成功后重置为 60 秒")
                    .field("托管", "被超过后退还全部出价").build())
                .button(8, clock(now));
            int[] steps = steps(late);
            for (int i = 0; i < steps.length; i++) {
                menu.button(10 + i, adjust(delta, steps[i], false, minimum, max));
                menu.button(14 + i, adjust(delta, steps[i], true, minimum, max));
            }
            Consumer<Player> again = who -> safe(who, () -> render(who, delta));
            menu.button(13, UiButton.of(GOLD_BLOCK, "¤", "拟出价", UiTone.ACTIVE)
                .field("拟出总额", gold(total)).field("加价", gold(delta))
                .left("恢复最低出价", who -> safe(who, () -> render(who, 0))).build());
            menu.button(29, UiButton.of(GOLD_INGOT, "✎", "精准加价").field("最少加价", gold(minimum))
                .left("输入加价金额", who -> app.input.open(who, "精准加价", "amount", "加价金额（金币）",
                    BigDecimal.valueOf(delta, rules().coin().decimals()).toPlainString(), "buy", again,
                    (x, text) -> {
                        long value;
                        try { value = rules().coin().parse(text); }
                        catch (IllegalArgumentException bad) { throw new MarketException("请输入有效的加价金额。"); }
                        validate(value);
                        render(x, value);
                    })).build());
            menu.button(31, UiButton.of(glow(EMERALD, true), "✔", "确认出价", UiTone.SUCCESS)
                .field("扣款总额", gold(total)).left("核对竞拍出价", who -> safe(who, () -> {
                    validate(delta);
                    app.trade.purchase(who, lot, item, total, again);
                })).build());
            menu.button(33, UiButton.of(WRITABLE_BOOK, "↺", "重置最低出价")
                .field("最低总价", gold(lot.price()+minimum))
                .left("重置到最低出价", who -> safe(who, () -> render(who, 0))).build());
            long currentWindow = ++renderId;
            var window = menu.access(who -> can(who, "buy")).build();
            app.ui.open(app.plugin, p, window);
            // 只有在玩家停留于竞拍台时才更新本地倒计时，不轮询数据库。
            p.getScheduler().runDelayed(app.plugin, task -> {
                var view = p.getOpenInventory();
                if (currentWindow != renderId || !view.title().equals(window.title())) return;
                Inventory top = view.getTopInventory();
                if (top.getSize() != 45) return;
                p.getScheduler().runAtFixedRate(app.plugin, timer -> {
                    if (currentWindow != renderId || !p.isOnline() || !p.getOpenInventory().getTopInventory().equals(top) || !can(p, "buy")) {
                        timer.cancel();
                        return;
                    }
                    long current = app.db.clock.millis();
                    if (current >= lot.ends()) {
                        timer.cancel();
                        p.closeInventory();
                        UiText.send(p, "市场", UiTone.INFO, "这份拍卖报价已到期，重新打开可查看最新状态。");
                    } else if (!late && lot.lastMinute(current)) {
                        timer.cancel();
                        safe(p, () -> render(p, delta));
                    } else {
                        top.setItem(8, clock(current).display());
                        app.skin.repaintClock(p);
                    }
                }, null, 1L, 20L);
            }, null, 2L);
        }

        private void validate(long delta) {
            long now = app.db.clock.millis();
            require(lot.ends() > now, "该轮报价已到期，请刷新。");
            require(delta >= floor(now), "当前至少加价 " + money(floor(now)) + "。");
            require(delta <= rules().maximum() - lot.price(), "总价超过上限。");
        }

        private UiButton clock(long now) {
            boolean late = lot.lastMinute(now);
            long seconds = Math.max(0, (lot.ends() - now + 999) / 1000);
            return UiButton.of(glow(CLOCK, late), "⌚", late ? "最后一分钟" : "拍卖倒计时",
                    late ? UiTone.DANGER : UiTone.INFO)
                .field("剩余", seconds / 60 + " 分 " + seconds % 60 + " 秒")
                .description("以提交时的最新报价和时间为准").build();
        }

        private UiButton adjust(long delta, int step, boolean plus, long min, long max) {
            long value = PriceEditor.adjust(delta, plus ? 1 : -1, step, 1, rules().coin().parse("1"), min, max);
            var button = UiButton.of(plus ? LIME_STAINED_GLASS_PANE : RED_STAINED_GLASS_PANE, plus ? "+" : "−",
                (plus ? "加价 " : "回退 ") + step + " 金币", plus ? UiTone.SUCCESS : UiTone.DANGER)
                .field("调整后拟出价", gold(lot.price() + value));
            if (value == delta) return button.locked(plus ? "已达最高出价" : "已是最低合法出价");
            return button.left("调整出价草稿", who -> safe(who, () -> {
                validate(value);
                render(who, value);
            })).build();
        }
    }
}
