package cn.hotcoco.market;

import cn.hotcoco.api.command.HelpTopic;
import cn.hotcoco.api.command.HotcocoCommand;
import static cn.hotcoco.market.MarketStyle.Role.*;
import cn.hotcoco.api.ui.*;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import static cn.hotcoco.market.Catalog.*;

final class MarketCommands extends Menu implements HotcocoCommand {
    private static final String ADMIN = "hotcocomarket.admin";
    MarketCommands(Market app) { super(app); }

    @Override
    public String helpTitle() {
        return "热可可市场";
    }
    @Override
    public List<HelpTopic> help() {
        return List.of(player("open", "浏览市场").details("输入 /market 或 /hotcoco market 都能直接进入市场。").build(),
            player("search", "按商品名查找一口价商品").arguments("<关键词>").example("钻石").build(),
            player("sell", "出售主手物品")
                .permission("hotcocomarket.sell")
                .details("可选一口价、拍卖、定点收购。每次上架都收费。")
                .build(),
            player("auction", "浏览限时拍卖").build(),
            player("requests", "浏览定点收购").build(),
            player("shops", "查看活跃交易者的店铺").aliases("shop").build(),
            player("me", "个人中心和收款提醒").build(),
            player("center", "个人中心、寄售、领取和交易记录").build(),
            player("mine", "管理我的在售商品").build(), player("pickup", "领取成交或退回的物品").build(),
            player("history", "查询消费或出售记录").arguments("[buy|sell] [关键词]").example("sell 钻石").build(),
            admin("admin", "市场管理面板").when(Player.class::isInstance).build(),
            admin("status", "营业状态、订单数和新单税率").build(), admin("reload", "重读市场配置").build(),
            admin("pause", "暂停新交易，保留到期结算与领取").build(), admin("resume", "恢复营业").build(),
            admin("audit", "查看前十条待补款和异常交接").build(),
            admin("retry", "钱包拒绝入账后补款")
                .arguments("<流水号> [confirm]")
                .details("只限已明确被拒绝的退款或卖款。控制台须补 confirm。")
                .build(),
            admin("resolve", "核对上次停服中断的物品交接")
                .arguments("<编号> <核对码> <moved|unmoved> [confirm]")
                .details("先查背包和存档。moved 表示物品已移动，unmoved 表示未移动。控制台须补 confirm。")
                .build());
    }
    private HelpTopic.Builder player(String name, String desc) {
        return HelpTopic.command(name, desc).category("玩家").when(Player.class::isInstance);
    }
    private HelpTopic.Builder admin(String name, String desc) {
        return HelpTopic.command(name, desc).category("管理").permission(ADMIN);
    }

    @Override
    public List<String> suggest(CommandSender sender, List<String> args) {
        if (args.size() == 2 && args.getFirst().equals("history")) return List.of("buy", "sell");
        if (args.size() == 4 && args.getFirst().equals("resolve") && sender.hasPermission(ADMIN))
            return List.of("moved", "unmoved");
        return List.of();
    }

    @Override
    public void execute(CommandSender sender, List<String> args) {
        if (!sender.hasPermission("hotcocomarket.use")) return;
        if (sender instanceof Player player) app.input.clear(player);
        String sub = args.isEmpty() ? "open" : args.getFirst();
        try {
            if (sender.hasPermission(ADMIN) && management(sender, sub, args)) return;
            if (!(sender instanceof Player p)) {
                usage(sender);
                return;
            }
            switch (sub) {
                case "open" -> home(p);
                case "sell" -> app.trade.sell(p);
                case "shop", "shops" -> app.browse.directory(p);
                case "center" -> app.personal.center(p);
                case "me" -> app.personal.center(p);
                case "mine" -> app.browse.show(p, Query.of(View.MINE));
                case "pickup" -> app.browse.show(p, Query.of(View.PICKUP));
                case "requests" -> app.browse.show(p, Query.of(View.REQUESTS));
                case "auction" -> app.browse.show(p, Query.of(View.AUCTIONS));
                case "search" -> {
                    if (args.size() < 2) {
                        usage(sender);
                        return;
                    }
                    app.browse.show(p, Query.of(View.FIXED).search(String.join(" ", args.subList(1, args.size()))));
                }
                case "history" -> {
                    if (args.size() > 1 && !List.of("sell", "buy").contains(args.get(1))) {
                        usage(sender);
                        return;
                    }
                    var view = args.size() > 1 && args.get(1).equals("sell") ? View.SOLD : View.BOUGHT;
                    app.browse.show(p,
                        Query.of(view).search(args.size() > 2 ? String.join(" ", args.subList(2, args.size())) : ""));
                }
                default -> usage(sender);
            }
        } catch (IllegalArgumentException bad) {
            usage(sender);
        } catch (RuntimeException error) {
            app.plugin.problem(sender, error);
        }
    }

    private void usage(CommandSender sender) {
        UiText.send(sender, "市场", UiTone.INFO, "请用 /hotcoco market help 查看可用操作。");
    }

    private boolean management(CommandSender sender, String sub, List<String> args) {
        switch (sub) {
            case "admin" -> {
                if (sender instanceof Player p) app.personal.admin(p);
            }
            case "status" -> reply(sender, app.db.status().thenApply(app.personal::summary));
            case "audit" ->
                reply(sender,
                    app.payments.blocked().thenCombine(app.listings.uncertain(),
                        (money, items)
                            -> "待补款 " + (money.isEmpty() ? "无" : String.join("\n", money)) + "\n待核对 "
                            + (items.isEmpty() ? "无" : String.join("\n", items))));
            case "reload" -> {
                if (args.size() != 1) {
                    usage(sender);
                    return true;
                }
                change(sender, "重读配置", "旧商品保留原税率", true, () -> app.plugin.reload(app.db));
            }
            case "pause", "resume" -> {
                if (args.size() != 1) {
                    usage(sender);
                    return true;
                }
                boolean pause = sub.equals("pause");
                change(sender, pause ? "暂停新交易" : "恢复营业", "本次运行有效，仍可领取和结算", true, () -> {
                    app.db.paused = pause;
                    return CompletableFuture.completedFuture(null);
                });
            }
            case "retry" -> {
                if (args.size() < 2 || args.size() > 3) {
                    usage(sender);
                    return true;
                }
                UUID id = UUID.fromString(args.get(1));
                change(sender, "重新入账", id.toString(), args.size() == 3 && args.getLast().equals("confirm"),
                    () -> app.payments.retry(id));
            }
            case "resolve" -> {
                if (args.size() < 4 || args.size() > 5 || !Set.of("moved", "unmoved").contains(args.get(3))) {
                    usage(sender);
                    return true;
                }
                long id = Long.parseLong(args.get(1)), token = Long.parseLong(args.get(2));
                boolean moved = args.get(3).equals("moved");
                change(sender, "核对 #" + id, "核对码 " + token + " · 物品" + (moved ? "已" : "未") + "移动，无法撤销",
                    args.size() == 5 && args.getLast().equals("confirm"),
                    () -> app.listings.reconcile(id, token, moved));
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private void change(CommandSender sender, String title, String detail, boolean approved,
        Supplier<CompletableFuture<Void>> operation) {
        Runnable apply = () -> {
            if (!sender.hasPermission(ADMIN)) return;
            app.plugin.getLogger().info(sender.getName() + " 请求" + title + " · " + detail);
            reply(sender, operation.get().thenApply(v -> title + "已处理，请查看市场状态。"));
        };
        if (sender instanceof Player p)
            confirm(p, title, (switch (title) {
                case "恢复营业" -> ACTION;
                case "重新入账" -> PRICE;
                case "重读配置" -> NAV;
                default -> RISK;
            }).icon(Material.COMPARATOR, title).description(detail).build(), "admin",
                app.personal::admin, x -> { x.closeInventory(); apply.run(); });
        else if (sender instanceof ConsoleCommandSender && approved)
            apply.run();
        else
            UiText.send(sender, "市场", UiTone.WARNING, "请由控制台核对后在末尾追加 confirm。");
    }

    private void reply(CommandSender sender, CompletableFuture<String> task) {
        task.whenComplete((text, error) -> app.plugin.later(sender, () -> {
            if (!sender.hasPermission(ADMIN)) return;
            if (error != null)
                app.plugin.problem(sender, error);
            else
                UiText.send(sender, "市场", UiTone.INFO, text);
        }));
    }
}
