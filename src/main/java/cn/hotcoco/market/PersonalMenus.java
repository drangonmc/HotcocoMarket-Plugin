package cn.hotcoco.market;

import cn.hotcoco.api.ui.*;
import cn.hotcoco.economy.api.Account;
import org.bukkit.entity.Player;
import java.util.function.Consumer;
import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class PersonalMenus extends Menu {
    PersonalMenus(Market app) { super(app); }

    UiButton entrance(Consumer<Player> next) {
        return icon(PLAYER_HEAD, "个人中心").description("出售、取物、查账和管理商铺")
            .left("打开个人中心", next).build();
    }

    void center(Player p) { center(p, this::home); }

    // 只读取待取与邀请数量。完整消费统计和钱包留到打开个人资料时再查。
    void center(Player p, Consumer<Player> back) {
        await(p, app.catalog.notices(user(p)), notices -> {
            var sell = icon(PAPER, "上架物品").description("先把要卖的物品拿在主手");
            var menu = child("个人中心", back)
                .button(4, icon(PLAYER_HEAD, "个人资料")
                    .left("查看钱包、签名和偏好", this::profile).build())
                .button(11, can(p, "sell")
                    ? sell.left("设置数量、售价和拍卖", app.trade::sell).build()
                    : sell.locked("没有寄售权限"))
                .button(13, icon(WRITABLE_BOOK, "我的在售")
                    .left("管理价格和下架", who -> app.browse.show(who, Query.of(View.MINE))).build())
                .button(15, icon(CLOCK, "我的竞拍")
                    .left("查看我领先的拍卖", who -> app.browse.show(who, Query.of(View.BIDS))).build())
                .button(29, icon(CHEST, "领取箱").field("待领取", notices.pickups() + " 份")
                    .left("取回商品或退货", who -> app.browse.show(who, Query.of(View.PICKUP))).build())
                .button(31, icon(BOOK, "交易记录")
                    .left("查看消费记录", who -> app.browse.show(who, Query.of(View.BOUGHT)))
                    .right("查看售出记录", who -> app.browse.show(who, Query.of(View.SOLD))).build())
                .button(33, icon(OAK_SIGN, "我的商铺").field("合作邀请", notices.invitations() + " 封")
                    .left("创建或管理商铺", app.stores::manage)
                    .right("查看合作邀请", app.stores::inbox).build());
            if (can(p, "admin")) {
                menu.button(8, icon(REDSTONE_TORCH, "市场管理").left("查看状态与经营规则", this::admin).build());
            }
            open(p, menu);
        });
    }

    void profile(Player p) {
        User player = user(p);
        await(p, app.catalog.account(player),
            view -> await(p, app.economy.balance(Account.player(player.id()), rules().coin().id()),
                balance -> display(p, view, balance)));
    }

    private void display(Player p, AccountView view, long balance) {
        var prefs = view.profile();
        var menu =
            child("个人资料 · " + p.getName(), this::center)
                .button(4,
                    icon(PLAYER_HEAD, p.getName())
                        .field("钱包", money(balance))
                        .field("商铺", view.shop() == null ? "个人卖家" : view.shop().title())
                        .field("签名", prefs.bio().isBlank() ? "尚未填写" : prefs.bio())
                        .left("修改公开签名，最多 48 字",
                            who -> ask(who, "个人签名 · 可留空", prefs.bio(), this::profile,
                                (x, s) -> update(x, prefs, new Profile(s, prefs.invitations(), prefs.alerts()))))
                        .build())
                .button(11, icon(GOLD_NUGGET, "累计买入")
                    .field("买入", view.bought() + " 笔").field("支出", money(view.spent())).build())
                .button(13, icon(CHEST, "物品概览")
                    .field("在售", view.selling() + " 份").field("待取", view.waiting() + " 份").build())
                .button(15, icon(EMERALD, "累计售出")
                    .field("卖出", view.sold() + " 笔").field("税后应收", money(view.income())).build())
                .button(30, UiControls.toggle(WRITABLE_BOOK, "允许合作邀请", "关闭后仍可处理已有邀请",
                    prefs.invitations(), "",
                    who -> update(who, prefs, new Profile(prefs.bio(), !prefs.invitations(), prefs.alerts())), null))
                .button(32, UiControls.toggle(NOTE_BLOCK, "收款提醒", "在线时提示卖款和竞价退款",
                    prefs.alerts(), "",
                    who -> update(who, prefs, new Profile(prefs.bio(), prefs.invitations(), !prefs.alerts())), null));
        open(p, menu);
    }

    private void update(Player p, Profile before, Profile after) {
        if (can(p, "use")) done(p, app.shops.updateProfile(user(p), before, after), "个人设置已保存。", this::profile);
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
                child("市场管理", this::center)
                    .button(4,
                        icon(REDSTONE_TORCH, pause ? "营业中" : "暂停新交易")
                            .field("在售", status.live() + " 份")
                            .field("领取箱", status.waiting() + " 份")
                            .field("待结算", status.charging() + " 笔")
                            .left("刷新状态", this::admin)
                            .build())
                    .button(11,
                        icon(GOLD_INGOT, "新单税率")
                            .field("计税方式", tax.floating() ? "浮动" : "固定")
                            .field("当前", Rules.Tax.percent(status.rate()))
                            .description("旧商品保留上架时的税率")
                            .left("修改税率和经营规则", this::settings)
                            .build())
                    .button(13,
                        icon(COMPARATOR, "重载设置")
                            .description("重新读取配置，设置有误时保留旧值")
                            .left("核对并重新读取",
                                who -> confirm(who, "确认重载",
                                    icon(COMPARATOR, "更新市场规则").description("新规则仅作用于后续操作").build(),
                                    "admin", this::admin,
                                    x -> done(x, app.plugin.reload(app.db), "已重载市场配置。", this::admin)))
                            .build())
                    .button(15,
                        UiControls.danger(pause ? RED_DYE : LIME_DYE, pause ? "暂停新交易" : "恢复营业",
                            "只在本次运行有效，仍可领取、退款和到期结算", "",
                            who -> confirm(who, "切换营业状态",
                                icon(REDSTONE_TORCH, pause ? "暂停新交易" : "恢复营业")
                                    .description("仍可下架、领取和自动结算")
                                    .build(),
                                "admin", this::admin,
                                x -> {
                                    app.db.paused = pause;
                                    app.plugin.getLogger().info(x.getName() + " 设置暂停新交易=" + pause);
                                    admin(x);
                                })))
                    .button(30,
                        icon(BOOK, "异常核对")
                            .field("待补款", status.blocked() + " 笔")
                            .field("待核对", status.uncertain() + " 份")
                            .description("核对请用 /hotcoco market audit")
                            .build())
                    .button(32,
                        icon(SPYGLASS, "管理下架")
                            .description("右键查看商品详情，再用管理下架按钮")
                            .description("原物退给卖家，已有出价退给买家")
                            .left("前往市场", this::home)
                            .build());
            open(p, menu, "admin");
        });
    }

    private void settings(Player p) {
        var current = rules();
        var menu = child("经营规则 · 管理员", this::admin)
                       .button(4,
                           icon(BOOK, "仅对新操作生效")
                               .description("上排是税率，下排是商铺和寄售规则")
                               .description("确认后写入配置，自动保留上一次备份")
                               .build());
        for (var field : RuleEditor.Setting.values()) {
            boolean toggle = field == RuleEditor.Setting.MODE || field == RuleEditor.Setting.AUCTIONS;
            int n = field.ordinal();
            var material = switch (field) {
                case MODE, AUCTIONS -> LEVER;
                case WINDOW, HOURS -> CLOCK;
                case SALES, MAX_LISTINGS -> CHEST;
                case PARTNERS -> PLAYER_HEAD;
                case CREATE, RENAME -> OAK_SIGN;
                default -> GOLD_NUGGET;
            };
            String value = field.display.apply(current);
            var button = icon(material, field.title).field("当前", value);
            if (toggle)
                button.left(
                    "切换并确认", who -> apply(who, new RuleEditor.Change(field, current, field.parse(current, ""))));
            else
                button.left("输入新数值",
                    who -> ask(who, field.title, value, this::settings,
                        (x, s) -> apply(x, new RuleEditor.Change(field, current, field.parse(current, s)))));
            menu.button(n < 7 ? 10 + n : 28 + n - 7, button.build());
        }
        open(p, menu, "admin");
    }

    private void apply(Player p, RuleEditor.Change change) {
        var field = change.setting();
        var subject = icon(COMPARATOR, field.title)
                          .field("原设置", field.display.apply(change.before()))
                          .field("新设置", change.label())
                          .description("写入配置文件，重启后保留")
                          .build();
        confirm(p, "确认修改规则", subject, "admin", this::settings, who -> {
            app.plugin.getLogger().info(who.getName() + " 请求修改 " + field.path + " 为 " + change.label());
            done(who, app.plugin.configure(app.db, change), "已保存新的经营规则。", this::settings);
        });
    }
}
