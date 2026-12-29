package cn.hotcoco.market;

import static cn.hotcoco.market.MarketStyle.Role.*;
import cn.hotcoco.api.ui.*;
import cn.hotcoco.economy.api.Account;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import java.util.function.Consumer;
import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class PersonalMenus extends Menu {
    PersonalMenus(Market app) { super(app); }

    UiButton entrance(Player viewer, int waiting, Consumer<Player> next) {
        var button = head(user(viewer), "个人中心").description("上架、领取和查看交易记录");
        if (waiting > 0) button.badge("待领取 " + waiting + " 份", MarketStyle.GOOD);
        return button.left("进入个人中心", next).build();
    }

    void center(Player p) { center(p, this::home); }

    void center(Player p, Consumer<Player> back) {
        User viewer = user(p);
        var account = app.catalog.account(viewer);
        var balance = app.economy.balance(Account.player(viewer.id()), rules().coin().id());
        await(p, account.thenCombine(balance, Pair::new), pair -> display(p, pair.view(), pair.balance(), back));
    }

    private record Pair(AccountView view, long balance) {}

    private void display(Player p, AccountView view, long balance, Consumer<Player> back) {
        var prefs = view.profile();
        boolean admin = can(p, "admin");
        var overview = head(user(p), p.getName())
            .field("钱包", gold(balance))
            .field("累计买入", MarketStyle.number(view.bought() + " 笔 ", MarketStyle.VALUE).append(gold(view.spent())))
            .field("物品概览", "在售 " + view.selling() + " 份 · 待领 " + view.waiting() + " 份")
            .field("累计售出", MarketStyle.number(view.sold() + " 笔 ", MarketStyle.VALUE).append(gold(view.income())))
            .field("店铺简介", prefs.bio().isBlank() ? "尚未填写" : prefs.bio())
            .left("编辑个人店铺简介", who -> ask(who, "店铺简介 · 可留空", prefs.bio(), this::center,
                (x, text) -> update(x, prefs, new Profile(text, prefs.invitations(), prefs.alerts())))).build();
        var menu = ChestMenu.child(app.skin.title(p, ChestTitle.of("☺", "个人中心", "待领取 " + view.waiting() + " 份", ChestTitle.TEAL), 4), back, this::home).rows(4)
            .button(4, overview)
            .guide(GuideBook.builder("个人中心说明", "个人交易", "上排管理交易，下排取货和查账")
                .field("交易记录", "左键查消费，右键查售出").field("领取箱", "到期退回的货物可付费重新上架").build())
            .button(admin ? 7 : 8, NAV.icon(glow(BELL, prefs.alerts()), "收款提醒")
                .field("状态", Component.text(prefs.alerts() ? "已开启" : "已关闭", prefs.alerts() ? MarketStyle.GOOD : MarketStyle.LABEL))
                .description("在线时提示卖款和托管退款")
                .on(UiClick.LEFT, prefs.alerts() ? "关闭提醒" : "开启提醒", UiSound.CHANGE,
                    who -> update(who, prefs, new Profile(prefs.bio(), prefs.invitations(), !prefs.alerts()))).build())
            .button(11, can(p, "sell") ? ACTION.icon(PAPER, "上架物品").description("主手拿好待售物品或收购样品")
                .left("进入上架页面", app.trade::sell).build() : ACTION.icon(PAPER, "上架物品").locked("没有寄售权限"))
            .button(13, ARCHIVE.icon(WRITABLE_BOOK, "我的在售").description("一口价、限时拍卖与定点收购")
                .left("查看我的店铺", who -> app.browse.show(who, Query.of(View.MINE))).build())
            .button(15, PRICE.icon(CLOCK, "我的竞拍").left("查看领先中的拍卖", who -> app.browse.show(who, Query.of(View.BIDS))).build())
            .button(20, ACTION.icon(CHEST, "领取箱").field("待领取", view.waiting() + " 份")
                .left("领取商品与退货", who -> app.browse.show(who, Query.of(View.PICKUP))).build())
            .button(22, ARCHIVE.icon(BOOK, "交易记录").left("查看消费记录", who -> app.browse.show(who, Query.of(View.BOUGHT)))
                .right("查看售出记录", who -> app.browse.show(who, Query.of(View.SOLD))).build())
            .button(24, SHOP.icon(OAK_SIGN, "我的商铺").locked("正在加紧更新中"));
        if (admin) menu.button(8, NAV.icon(REDSTONE_TORCH, "市场管理").left("进入市场管理", this::admin).build());
        open(p, menu);
    }

    private void update(Player p, Profile before, Profile after) {
        if (can(p, "use")) done(p, app.shops.updateProfile(user(p), before, after), "个人设置已保存。", this::center);
    }

    String summary(Status status) {
        return (app.db.paused ? "暂停新交易" : "营业中") + " · 在售 " + status.live() + " · 待取 " + status.waiting()
            + " · 待结算 " + status.charging() + " · 待补款 " + status.blocked() + " · 待核对 " + status.uncertain()
            + " · 新单税率 " + Rules.Tax.percent(status.rate());
    }

    void admin(Player p) {
        if (!can(p, "admin")) return;
        await(p, app.db.status(), status -> {
            boolean pause = !app.db.paused;
            var tax = rules().tax();
            var menu =
                child(p, "⚙", "市场管理", pause ? "营业中" : "已暂停", this::center)
                    .guide(GuideBook.builder("市场管理说明", "管理员必读", "日常设置和异常核对")
                        .field("调税", "金锭打开规则，已上架商品锁定原税率")
                        .field("下架", "打开商品详情，选择右下角管理下架")
                        .warning("先查流水和领取箱，避免重复补款").command("/market audit").build())
                    .button(4,
                        (pause ? ACTION : RISK).icon(REDSTONE_TORCH, pause ? "营业中" : "暂停新交易")
                            .field("在售", status.live() + " 份")
                            .field("领取箱", status.waiting() + " 份")
                            .field("待结算", status.charging() + " 笔")
                            .left("刷新状态", this::admin)
                            .build())
                    .button(11,
                        PRICE.icon(GOLD_INGOT, "新单税率")
                            .field("计税方式", tax.floating() ? "浮动" : "固定")
                            .field("当前", Component.text(Rules.Tax.percent(status.rate()), MarketStyle.MONEY))
                            .description("旧商品保留上架时的税率")
                            .left("修改税率和经营规则", this::settings)
                            .build())
                    .button(13,
                        NAV.icon(COMPARATOR, "重载设置")
                            .description("重新读取配置，设置有误时保留旧值")
                            .left("核对并重新读取",
                                who -> confirm(who, "确认重载",
                                    NAV.icon(COMPARATOR, "更新市场规则").description("新规则仅作用于后续操作").build(),
                                    "admin", this::admin,
                                    x -> done(x, app.plugin.reload(app.db), "已重载市场配置。", this::admin)))
                            .build())
                    .button(15,
                        (pause ? RISK : ACTION).icon(pause ? RED_DYE : LIME_DYE, pause ? "暂停新交易" : "恢复营业")
                            .description("本次运行有效，仍可领取、退款和到期结算")
                            .left("核对营业状态",
                            who -> confirm(who, "切换营业状态",
                                (pause ? RISK : ACTION).icon(REDSTONE_TORCH, pause ? "暂停新交易" : "恢复营业")
                                    .description("仍可下架、领取和自动结算")
                                    .build(),
                                "admin", this::admin,
                                x -> {
                                    app.db.paused = pause;
                                    app.plugin.getLogger().info(x.getName() + " 设置暂停新交易=" + pause);
                                    admin(x);
                                })).build())
                    .button(30,
                        RISK.icon(BOOK, "异常核对")
                            .field("待补款", status.blocked() + " 笔")
                            .field("待核对", status.uncertain() + " 份")
                            .description("核对请用 /hotcoco market audit")
                            .build())
                    .button(32,
                        RISK.icon(SPYGLASS, "管理下架")
                            .description("打开商品详情，选择右下角管理下架")
                            .description("原物退给卖家，已有出价退给买家")
                            .left("前往市场", this::home)
                            .build());
            open(p, menu, "admin");
        });
    }

    private void settings(Player p) {
        var current = rules();
        var menu = child(p, "⚙", "经营规则", "管理员", this::admin)
            .guide(GuideBook.builder("规则修改说明", "管理员必读", "上排调税率，下排调个人寄售和拍卖")
                .field("生效范围", "原商品沿用上架时的税率")
                .field("配置备份", "保存前备份上一份配置")
                .warning("改动前请先核对单位和适用范围").command("/market admin").build());
        int n = 0;
        for (var field : RuleEditor.Setting.values()) {
            if (field == RuleEditor.Setting.CREATE || field == RuleEditor.Setting.RENAME
                || field == RuleEditor.Setting.PARTNERS) continue;
            boolean toggle = field == RuleEditor.Setting.MODE || field == RuleEditor.Setting.AUCTIONS;
            var material = switch (field) {
                case MODE, AUCTIONS -> LEVER;
                case WINDOW, HOURS, FIXED_HOURS -> CLOCK;
                case SALES, MAX_LISTINGS -> CHEST;
                case PARTNERS -> PLAYER_HEAD;
                case CREATE, RENAME -> OAK_SIGN;
                default -> GOLD_NUGGET;
            };
            String value = field.display.apply(current);
            var button = settingRole(field).icon(material, field.title);
            switch (field) {
                case PUBLISH_FEE -> button.field("当前", gold(current.publishFee()));
                case RENEW_FEE -> button.field("当前", gold(current.renewFee()));
                case BID_STEP -> button.field("当前", gold(current.step()));
                default -> button.field("当前", settingValue(field, value));
            }
            if (toggle)
                button.left(
                    "切换并确认", who -> apply(who, new RuleEditor.Change(field, current, field.parse(current, ""))));
            else
                button.left("输入新数值",
                    who -> app.input.open(who, field.title, "setting", "新数值", value, "admin", this::settings,
                        (x, s) -> apply(x, new RuleEditor.Change(field, current, field.parse(current, s)))));
            menu.button(n < 7 ? 10 + n : 28 + n - 7, button.build());
            n++;
        }
        open(p, menu, "admin");
    }

    private static MarketStyle.Role settingRole(RuleEditor.Setting field) {
        return switch (field) {
            case SALES, WINDOW, PARTNERS, MAX_LISTINGS, HOURS, AUCTIONS, FIXED_HOURS -> NAV;
            default -> PRICE;
        };
    }

    private static Component settingValue(RuleEditor.Setting field, String value) {
        return switch (field) {
            case FIXED, BASE, STEP, CAP -> Component.text(value + "%", MarketStyle.MONEY);
            case BID_STEP, PUBLISH_FEE, RENEW_FEE, CREATE, RENAME -> Component.text(value, MarketStyle.MONEY);
            case AUCTIONS -> Component.text(value, "开启".equals(value) ? MarketStyle.GOOD : MarketStyle.WARN);
            default -> Component.text(value, MarketStyle.VALUE);
        };
    }

    private void apply(Player p, RuleEditor.Change change) {
        var field = change.setting();
        var subject = settingRole(field).icon(COMPARATOR, field.title)
                          .field("原设置", settingValue(field, field.display.apply(change.before())))
                          .field("新设置", settingValue(field, change.label()))
                          .description("写入配置文件，重启后保留")
                          .build();
        confirm(p, "确认修改规则", subject, "admin", this::settings, who -> {
            app.plugin.getLogger().info(who.getName() + " 请求修改 " + field.path + " 为 " + change.label());
            done(who, app.plugin.configure(app.db, change), "已保存新的经营规则。", this::settings);
        });
    }
}
