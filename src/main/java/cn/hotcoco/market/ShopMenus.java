package cn.hotcoco.market;

import cn.hotcoco.api.text.Gradient;
import cn.hotcoco.api.ui.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import java.util.function.Consumer;

import static cn.hotcoco.market.Catalog.*;
import static cn.hotcoco.market.Model.*;
import static org.bukkit.Material.*;

final class ShopMenus extends Menu {
    ShopMenus(Market app) { super(app); }

    UiButton sign(Shop shop, Consumer<Player> action) {
        return icon(Material.valueOf(shop.icon()), shop.title())
            .field("店主", shop.owner().name())
            .description(shop.bio().isBlank() ? "欢迎光临" : shop.bio())
            .left("浏览商铺商品", action)
            .build();
    }

    void directory(Player p) { directory(p, "", 0); }

    private void directory(Player p, String keyword, int offset) {
        await(p, app.catalog.stores(keyword, offset), page -> {
            var menu = child("商铺街 · " + page.total(), this::home)
                           .button(4,
                               UiControls.search("搜店名、店主或简介", keyword, page.total(),
                                   who -> ask(who, "搜索商铺", keyword,
                                       x -> directory(x, keyword, offset), (x, text) -> directory(x, text, 0)),
                                   who -> directory(who, "", 0)))
                           .button(7, icon(OAK_SIGN, "我的商铺").left("创建或管理", this::manage).build());
            sections(menu, page, (who, start) -> directory(who, keyword, start));
            if (page.items().isEmpty())
                menu.button(22, icon(ITEM_FRAME, "暂无匹配的店铺").left("查看我的商铺", this::manage).build());
            menu.items(page.items().size(), i -> {
                var shop = page.items().get(i);
                return sign(shop, who -> app.browse.show(who, Query.of(View.MARKET).at(shop)));
            });
            open(p, menu);
        });
    }

    void manage(Player p) {
        await(p, app.shops.team(user(p)), team -> {
            var shop = team.shop();
            var menu = child("我的商铺", this::home)
                           .button(7, icon(WRITABLE_BOOK, "合作邀请").left("处理邀请", this::inbox).build());
            if (shop == null) {
                var setup = icon(OAK_SIGN, "创建商铺")
                                .field("费用", money(rules().createFee()))
                                .description("店主可邀请 " + rules().partners() + " 位合伙人")
                                .description("入店后新商品自动挂在店铺，谁上架谁收款")
                                .description("不建店也可以直接个人寄售");
                menu.button(22,
                    can(p, "shop") ? setup.left("填写名称和简介", who -> name(who, null)).build()
                                   : setup.locked("没有开店权限"));
            } else {
                menu.button(4, sign(shop, who -> app.browse.show(who, Query.of(View.MARKET).at(shop))));
                menu.button(13,
                    icon(PLAYER_HEAD, "经营成员")
                        .description("含店主，最多 " + (rules().partners() + 1) + " 人")
                        .description("店主可撤回邀请或移出成员")
                        .left("管理成员、退出店铺", this::members)
                        .build());
                boolean owner = shop.ownedBy(user(p));
                if (owner && can(p, "shop")) {
                    menu.button(11,
                        icon(NAME_TAG, "更改店名")
                            .field("费用", money(rules().renameFee()))
                            .left("填写新店名", who -> name(who, shop))
                            .build());
                    menu.button(15,
                        icon(BOOK, "店铺简介")
                            .description(shop.bio().isBlank() ? "暂未填写" : shop.bio())
                            .left("免费修改，最多 48 字",
                                who -> ask(who, "修改店铺简介", shop.bio(), this::manage,
                                    (x, s) -> decorate(x, shop, s, shop.icon())))
                            .build());
                    menu.button(29,
                        icon(PAINTING, "更换招牌")
                            .description("免费修改商铺图标")
                            .left("挑选图标", who -> icons(who, shop))
                            .build());
                    menu.button(31,
                        icon(WRITABLE_BOOK, "邀请合伙人")
                            .field("有效期", rules().inviteHours() + " 小时")
                            .description("邀请发出就占名额，可在经营成员中撤回")
                            .left("选择一位玩家", who -> invite(who, shop))
                            .build());
                    menu.button(33,
                        UiControls.danger(BARRIER, "关闭商铺", "成员全部离店，商品改为个人寄售，开店费不退", "",
                            who -> confirm(who, "确认关闭商铺",
                                icon(BARRIER, shop.title())
                                    .description("解散成员，商品转个人，拍卖继续，不退款")
                                    .build(),
                                "shop", this::manage,
                                x -> done(x, app.shops.close(user(x), shop), "已关闭商铺。", this::manage))));
                } else {
                    menu.button(31,
                        icon(PAPER, "共同经营")
                            .description("新商品会在店内展示，可随时查看自己的货")
                            .description("你只能调整自己商品的价格和领取个人款项")
                            .left("我的在售", who -> app.browse.show(who, Query.of(View.MINE)))
                            .build());
                }
            }
            open(p, menu);
        });
    }

    private void name(Player p, Shop shop) {
        ask(p, shop == null ? "店名 · 最多 16 字" : "更换店名", shop == null ? "" : shop.title(), this::manage,
            (who, text) -> {
                String title = MarketException.clean(text, 16, false);
                if (shop == null)
                    ask(who, "店铺简介 · 可留空，最多 48 字", "", this::manage,
                        (x, bio) -> confirmName(x, null, title, MarketException.clean(bio, 48, true)));
                else
                    confirmName(who, shop, title, shop.bio());
            });
    }

    private void confirmName(Player p, Shop shop, String title, String bio) {
        var quote = rules();
        String action = shop == null ? "创建商铺" : "更改店名";
        var subject = icon(OAK_SIGN, action)
                          .field("店名", title)
                          .field("简介", bio.isBlank() ? "未填写" : bio)
                          .field("费用", quote.money(shop == null ? quote.createFee() : quote.renameFee()))
                          .build();
        confirm(p, "确认" + action, subject, "shop", this::manage,
            who -> done(who, app.shops.name(user(who), shop, title, bio, quote), action + "成功。", this::manage));
    }

    private void icons(Player p, Shop shop) {
        var menu = child("选择招牌", this::manage).items(Shops.ICONS.size(), n -> {
            String icon = Shops.ICONS.get(n);
            Material type = Material.valueOf(icon);
            return icon(type, shop.title())
                .field("招牌", Component.translatable(type.translationKey()))
                .left("使用这个招牌", who -> decorate(who, shop, shop.bio(), icon))
                .build();
        });
        open(p, menu, "shop");
    }

    private void decorate(Player p, Shop shop, String bio, String icon) {
        if (can(p, "shop")) done(p, app.shops.decorate(user(p), shop, bio, icon), "商铺已更新。", this::manage);
    }

    private void invite(Player p, Shop shop) {
        var picker = PlayerPicker
                         .builder(this::manage, this::home,
                             (who, choice) -> {
                                 var target = new User(choice.id(), choice.name());
                                 var subject = icon(PLAYER_HEAD, "合作邀请")
                                                   .field("邀请", target.name())
                                                   .field("商铺", shop.title())
                                                   .description("对方接受后可在店内出售自己的物品")
                                                   .build();
                                 confirm(who, "确认发出邀请", subject, "shop", this::manage,
                                     x -> done(x, app.shops.invite(user(x), shop, target), "合作邀请已发出。", z -> {
                                         app.plugin.alert(new Alert(target,
                                             "收到「" + shop.title()
                                                 + ("」的合作邀请，请到 /hotcoco market "
                                                     + "的铃铛查看。")));
                                         manage(z);
                                     }));
                             })
                         .access(who -> can(who, "shop"))
                         .title(Gradient.BRAND.text("邀请合伙人"))
                         .hint("邀请共同经营")
                         .build();
        app.ui.pick(app.plugin, p, picker);
    }

    void inbox(Player p) {
        await(p, app.shops.invitations(user(p)), invites -> {
            var menu = child("合作邀请", this::manage);
            if (invites.isEmpty()) menu.button(22, icon(PAPER, "暂无待处理邀请").build());
            menu.items(invites.size(), n -> {
                var invite = invites.get(n);
                var button =
                    icon(OAK_SIGN, invite.title()).field("店主", invite.owner()).description("每人只能经营一家商铺");
                if (can(p, "shop")) button.left("接受邀请", who -> answer(who, invite, true));
                return button.right("拒绝邀请", who -> answer(who, invite, false)).build();
            });
            open(p, menu);
        });
    }

    private void answer(Player p, Invite invitation, boolean accept) {
        String title = accept ? "加入商铺" : "拒绝邀请";
        var button = icon(OAK_SIGN, invitation.title())
                         .field("店主", invitation.owner())
                         .description(accept ? "免费加入，其他待处理邀请会一并清除" : "仅拒绝本次邀请")
                         .build();
        confirm(p, title, button, accept ? "shop" : "use", this::inbox,
            who -> done(who, app.shops.respond(user(who), invitation, accept), accept ? "已加入商铺。" : "已拒绝邀请。",
                this::manage));
    }

    private void members(Player p) {
        await(p, app.shops.team(user(p)), team -> {
            var shop = team.shop();
            if (shop == null) {
                manage(p);
                return;
            }
            var menu = child("经营成员 · " + shop.title(), this::manage);
            menu.items(team.people().size(), i -> {
                var member = team.people().get(i);
                var target = member.player();
                boolean boss = shop.ownedBy(target);
                boolean self = target.id().equals(p.getUniqueId());
                var button = icon(PLAYER_HEAD, target.name())
                                 .badge(boss                ? "店主"
                                         : member.invited() ? "待接受"
                                                            : "合伙人");
                if (!boss && (self || (shop.ownedBy(user(p)) && can(p, "shop")))) {
                    String action = self ? "退出店铺" : member.invited() ? "撤回邀请" : "移出店铺";
                    String warning = member.invited() ? "该邀请立即失效" : "该成员的商品转为个人寄售，款项仍归本人";
                    button.description(warning).on(UiClick.SHIFT_RIGHT, action, UiSound.CLICK,
                        who -> confirm(who, action, icon(PLAYER_HEAD, target.name()).description(warning).build(),
                            self ? "use" : "shop", this::members,
                            x -> done(x, app.shops.remove(user(x), shop, member), action + "成功。", this::manage)));
                }
                return button.build();
            });
            open(p, menu);
        });
    }
}
