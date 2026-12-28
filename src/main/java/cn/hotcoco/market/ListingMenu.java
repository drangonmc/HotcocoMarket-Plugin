package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.Consumer;

import static cn.hotcoco.market.MarketException.require;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

/** 一次打开一份不可变草稿。价格为整份的最小货币单位，数量为单组数量。 */
final class ListingMenu extends Menu {
    private static final int[] STEPS = {1, 10, 50};

    ListingMenu(Market app) { super(app); }

    record Edit(ItemStack sample, String title, Catalog.Quote quote, Sale mode, long price, int qty, int factor) {
        int max() { return mode == Sale.REQUEST ? sample.getMaxStackSize() : sample.getAmount(); }
        Edit quantity(int value) { return new Edit(sample,title,quote,mode,price,Math.clamp(value, 1, max()),factor); }
        Edit amount(long value) { return new Edit(sample,title,quote,mode,value,qty,factor); }
        Edit multiply() { return new Edit(sample,title,quote,mode,price,qty,factor == 1 ? 10 : factor == 10 ? 100 : 1); }
        Edit type(Sale next) { return new Edit(sample,title,quote,next,price,qty,factor).quantity(qty); }
    }

    void start(Player p) {
        if (!can(p, "sell")) return;
        var item = p.getInventory().getItemInMainHand().clone();
        if (item.isEmpty() || item.getAmount() > item.getMaxStackSize() || rules().denied().contains(item.getType().name())) {
            UiText.send(p, "市场", UiTone.WARNING, "请在主手拿好可出售的物品或收购样品。");
            return;
        }
        await(p, app.catalog.quote(user(p)), quote -> render(p, new Edit(item, ItemNames.name(item, quote.rules()),
            quote, Sale.FIXED, 0, item.getAmount(), 1)));
    }

    private void render(Player p, Edit e) {
        var r = e.quote().rules();
        boolean demand = e.mode() == Sale.REQUEST;
        boolean auction = e.mode() == Sale.AUCTION;
        String priceName = auction ? "起拍总价" : demand ? "收购总价" : "整份售价";
        var title = ChestTitle.of("↑", caption(ItemNames.limit(e.title(), 10)) + " ×" + e.qty(),
            titleGold(e.price()).append(Component.text(" · " + e.mode().title, ChestTitle.TEAL)));
        var menu = ChestMenu.child(app.skin.title(p, title, 6), app.personal::center, this::home);
        var item = ItemPresentation.fromOriginal(e.sample(), r, "✋", e.title(), e.qty())
            .field(priceName, gold(e.price())).field("锁定税率", Rules.Tax.percent(e.quote().rate()))
            .field("上架费", gold(r.publishFee())).build();
        menu.button(4, item).guide(GuideBook.builder("上架说明", e.mode().title, "红绿调总价，橙蓝调数量")
            .field("精确输入", "下方金锭输入总价，书与笔输入数量")
            .warning(demand ? "保留主手样品，全额托管收购款，撤单退回本金" : "确认后收取上架费并寄存物品").build());
        Sale next = switch (e.mode()) {
            case FIXED -> r.auctions() && can(p, "auction") ? Sale.AUCTION : Sale.REQUEST;
            case AUCTION -> Sale.REQUEST;
            case REQUEST -> Sale.FIXED;
        };
        menu.button(8, UiButton.of(modeIcon(e.mode()), "⇄", e.mode().title)
            .description("一口价 / 限时拍卖 / 定点收购")
            .left("切换至" + next.title, who -> render(who, e.type(next))).build());

        for (int i = 0; i < 3; i++) {
            menu.button(10 + i, priceStep(e, -1, STEPS[i]));
            menu.button(14 + i, priceStep(e, 1, STEPS[i]));
            menu.button(19 + i, quantityStep(e, -1, i));
            menu.button(23 + i, quantityStep(e, 1, i));
        }
        menu.button(13, UiButton.of(e.factor() == 1 ? GOLD_NUGGET : e.factor() == 10 ? GOLD_INGOT : GOLD_BLOCK,
            "¤", priceName + " ×" + e.factor(), UiTone.ACTIVE).field("当前总价", gold(e.price()))
            .left("切换至 " + e.multiply().factor() + " 倍", who -> render(who, e.multiply())).build());
        var unit = BigDecimal.valueOf(e.price(), r.coin().decimals()).divide(BigDecimal.valueOf(e.qty()),
            Math.max(2, r.coin().decimals() + 1), RoundingMode.HALF_UP);
        menu.button(22, UiButton.of(CHEST, "№", "数量 " + e.qty() + " / " + e.max())
            .field("折合单价", Component.text("约 " + unit.toPlainString() + " " + r.coin().name(), UiTone.ACTIVE.color))
            .left("恢复全组", who -> render(who, e.quantity(e.max()))).build());

        Consumer<Player> back = who -> render(who, e);
        menu.button(29, UiButton.of(GOLD_INGOT, "✎", "精确输入售价").field(priceName, gold(e.price()))
            .left("输入整份总价", who -> amount(who, priceName, e.price(), back, (x, value) -> render(x, e.amount(value)))).build());
        if (auction) menu.button(31, icon(CLOCK, "固定拍卖时长").field("时长", r.minutes() / 60 + " 小时")
            .field("最少加价", gold(r.step())).description("最后一分钟最少加价 100 金币，成功后重置为 60 秒").build());
        menu.button(33, UiButton.of(WRITABLE_BOOK, "✐", "精确输入数量")
            .field("范围", "1 至 " + e.max()).left("输入数量", who ->
                app.input.open(who, "精确输入数量", "quantity", "物品数量", Integer.toString(e.qty()), "sell", back, (x, text) -> {
                    require(text.matches("[0-9]{1,4}"), "数量必须为正整数。");
                    int n = Integer.parseInt(text);
                    require(n >= 1 && n <= e.max(), "数量应在 1 至 " + e.max() + " 之间。");
                    render(x, e.quantity(n));
                })).build());
        var publish = terms(UiButton.of(glow(EMERALD, true), "☑", "核对并上架", UiTone.SUCCESS), e);
        menu.button(40, e.price() < r.minimum() ? publish.locked("请先设置整份总价")
            : publish.left("查看上架确认", who -> safe(who, () -> confirmListing(who, e, back))).build());
        open(p, menu, "sell");
    }

    private static Material modeIcon(Sale sale) {
        return switch (sale) { case FIXED -> EMERALD; case AUCTION -> CLOCK; case REQUEST -> GOLD_INGOT; };
    }

    private UiButton.Builder terms(UiButton.Builder button, Edit e) {
        var r = e.quote().rules();
        boolean demand = e.mode() == Sale.REQUEST;
        button.field("交易类型", e.mode().title).field("整份总价", gold(e.price()))
            .field("上架费", gold(r.publishFee())).field("成交税率", Rules.Tax.percent(e.quote().rate()))
            .field("有效期", (e.mode() == Sale.AUCTION ? r.minutes()/60 : r.hours()) + " 小时");
        if (demand) {
            button.description("只取样，不扣物。取消或到期退还收购本金");
            if (e.price() <= r.coin().maximum() - r.publishFee())
                button.field("合计扣款", gold(e.price() + r.publishFee()));
            else button.description("本金和上架费超过钱包上限");
        } else button.field("成交后税后入账", gold(e.price() - Rules.Tax.fee(e.price(), e.quote().rate())));
        return button;
    }

    private void confirmListing(Player p, Edit e, Consumer<Player> back) {
        boolean demand = e.mode() == Sale.REQUEST;
        boolean auction = e.mode() == Sale.AUCTION;
        Rules r = e.quote().rules();
        r.checkPrice(e.price());
        long charge = r.charge(e.price(), demand);
        var goods = ItemNames.goods(e.sample(), e.qty(), r);
        var subject = terms(ItemPresentation.fromOriginal(e.sample(), r, "↑", e.title(), e.qty()), e).build();
        confirm(p, "确认上架", subject, auction ? "auction" : "sell", back, who -> {
            require(can(who, "sell") && !who.isDead() && e.sample().equals(who.getInventory().getItemInMainHand()),
                "主手物品或权限已变化，请重新上架。");
            var draft = new Draft(user(who), null, goods, e.price(), auction ? r.minutes() : 0, e.quote().rate(), r);
            done(who, demand ? app.listings.funding.request(draft) : app.inventory.consign(who, e.sample(), draft),
                "上架成功。", x -> app.browse.show(x, Catalog.Query.of(switch (e.mode()) {
                    case FIXED -> Catalog.View.FIXED;
                    case AUCTION -> Catalog.View.AUCTIONS;
                    case REQUEST -> Catalog.View.REQUESTS;
                })));
        }, titleGold(charge));
    }

    void amount(Player p, String name, long current, Consumer<Player> back, java.util.function.BiConsumer<Player, Long> accept) {
        app.input.open(p, name, "amount", "金额（" + rules().coin().name() + "）",
            current == 0 ? "" : BigDecimal.valueOf(current, rules().coin().decimals()).toPlainString(), "sell", back,
            (who, value) -> accept.accept(who, rules().parse(value)));
    }

    private UiButton priceStep(Edit e, int direction, int step) {
        var r = e.quote().rules();
        long value = direction < 0 && e.price() == 0 ? 0 : PriceEditor.adjust(e.price(), direction, step, e.factor(),
            r.coin().parse("1"), r.minimum(), r.maximum());
        boolean add = direction > 0;
        var button = UiButton.of(new ItemStack(add ? LIME_STAINED_GLASS_PANE : RED_STAINED_GLASS_PANE, step),
            add ? "+" : "−", "总价 " + (step * e.factor()), add ? UiTone.SUCCESS : UiTone.DANGER)
            .field("调整后总价", gold(value));
        return value == e.price() ? button.locked("已到价格边界")
            : button.left(add ? "增加售价" : "减少售价", who -> render(who, e.amount(value))).build();
    }

    private UiButton quantityStep(Edit e, int direction, int index) {
        boolean add = direction > 0;
        int value = index == 2 ? (add ? e.max() : 1) : Math.clamp(e.qty() + direction * STEPS[index], 1, e.max());
        String label = index == 2 ? (add ? "最大数量" : "最小数量") : "数量 " + STEPS[index];
        var b = UiButton.of(new ItemStack(add ? LIGHT_BLUE_STAINED_GLASS_PANE : ORANGE_STAINED_GLASS_PANE,
            index == 1 ? 10 : 1), add ? "＋" : "−", label, add ? UiTone.INFO : UiTone.ACTIVE)
            .field("调整后数量", value + " 个");
        return value == e.qty() ? b.locked("已到数量边界")
            : b.left("设为 " + value + " 个", who -> render(who, e.quantity(value))).build();
    }
}
