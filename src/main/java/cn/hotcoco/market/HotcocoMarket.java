package cn.hotcoco.market;

import cn.hotcoco.api.HotcocoAPI;
import cn.hotcoco.api.command.Registration;
import cn.hotcoco.api.ui.*;
import cn.hotcoco.economy.api.Economy;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.ServiceUnregisterEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.time.Clock;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import static cn.hotcoco.market.MarketException.require;

/** 只处理依赖生命周期、调度、配置和统一反馈。 */
public final class HotcocoMarket extends JavaPlugin implements Listener {
    private HotcocoAPI api;
    private volatile Economy economy;
    private volatile Registration registration;
    private MarketShortcut shortcut;
    private MarketWindows windows;
    private volatile boolean stopping;
    private final AtomicBoolean starting = new AtomicBoolean();
    private final AtomicBoolean sweeping = new AtomicBoolean();
    private final AtomicBoolean reloading = new AtomicBoolean();

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            api = getServer().getServicesManager().load(HotcocoAPI.class);
            require(api != null && api.ui() != null, "请先启动 HotcocoAPI 0.6.0。");
            ChestTitle.of("✦", "玩家市场", net.kyori.adventure.text.Component.text("加载中", ChestTitle.GOLD));
            UiButton.Builder.class.getMethod("skin", java.util.UUID.class);
            shortcut = new MarketShortcut(this);
            getServer().getPluginManager().registerEvents(this, this);
            connect();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            failed(error);
        }
    }

    // 经济插件在建表之后才发布钱包。兼容服务已经存在和稍后发布两种顺序。
    @EventHandler
    public void available(ServiceRegisterEvent event) {
        if (event.getProvider().getService() == Economy.class) connect();
    }

    private void connect() {
        Economy wallet = getServer().getServicesManager().load(Economy.class);
        if (wallet == null || !starting.compareAndSet(false, true)) return;
        economy = wallet;
        try {
            var sql = api.databases(this).sql();
            require(sql.enabled(), "HotcocoAPI 默认数据库未启用。");
            var db = new MarketDb(sql, readRules(wallet), Clock.systemUTC());
            var index = new ItemIndex(this, db);
            db.initialize().thenCompose(v -> index.refresh(false)).whenComplete((count, error) -> global(() -> {
                if (error != null) {
                    failed(error);
                    return;
                }
                try {
                    getLogger().info("已整理 " + count + " 份旧商品的名称和预览，中文物品索引 " + ItemNames.size() + " 条。");
                    index.refresh(true).exceptionally(problem -> { report(problem); return 0; });
                    var app = new Market(this, api.ui(), db, wallet);
                    windows = app.windows;
                    registration = api.commands().register(
                        this, "market", "个人寄售、拍卖与定点收购", "hotcocomarket.use", new MarketCommands(app));
                    getServer().getAsyncScheduler().runAtFixedRate(this, task -> sweep(app), 1, 10, TimeUnit.SECONDS);
                    getLogger().info(
                        "玩家市场就绪 · /hotcoco market · " + sql.dialect() + " · " + db.rules.coin().name());
                    db.status()
                        .thenAccept(status -> {
                            if (status.uncertain() + status.blocked() > 0)
                                getLogger().warning("有待核对的交接或补款，请执行 hotcoco market audit。");
                        })
                        .exceptionally(this::report);
                } catch (RuntimeException | LinkageError ex) {
                    failed(ex);
                }
            }));
        } catch (Exception | LinkageError ex) {
            failed(ex);
        }
    }

    private void sweep(Market app) {
        if (!active() || !sweeping.compareAndSet(false, true)) return;
        app.listings.expire().thenCompose(n -> app.payments.pump()).whenComplete((ok, error) -> {
            sweeping.set(false);
            if (error != null) report(error);
        });
    }

    private Rules readRules(Economy wallet) throws Exception {
        var config = new YamlConfiguration();
        config.load(new File(getDataFolder(), "config.yml"));
        Rules rules = Rules.load(config, wallet.currencies());
        for (String type : rules.denied()) require(Material.getMaterial(type) != null, "禁售材质名无效 " + type);
        return rules;
    }

    CompletableFuture<Void> reload(MarketDb db) { return configure(db, null); }

    CompletableFuture<Void> configure(MarketDb db, RuleEditor.Change change) {
        var result = new CompletableFuture<Void>();
        if (!reloading.compareAndSet(false, true))
            return CompletableFuture.failedFuture(new MarketException("正在读取配置。"));
        getServer().getAsyncScheduler().runNow(this, task -> {
            try {
                var next = change == null ? readRules(economy)
                                          : RuleEditor.save(new File(getDataFolder(), "config.yml").toPath(),
                                                economy.currencies(), db.rules, change);
                require(next.coin().equals(db.rules.coin()), "运行中不能更换币种。");
                db.rules = next;
                result.complete(null);
            } catch (MarketException invalid) {
                result.completeExceptionally(invalid);
            } catch (Exception bad) {
                getLogger().log(Level.WARNING, "配置未生效，沿用上一次有效设置。", bad);
                result.completeExceptionally(new MarketException("配置未生效，已保留旧设置。请查看后台。"));
            } finally {
                reloading.set(false);
            }
        });
        return result;
    }

    @EventHandler
    public void dependencyStopped(PluginDisableEvent event) {
        String name = event.getPlugin().getName();
        if (active() && (name.equals("HotcocoAPI") || name.equals("HotcocoEconomy"))) {
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @EventHandler
    public void gone(ServiceUnregisterEvent event) {
        Object gone = event.getProvider().getProvider();
        if (active() && (gone == api || gone == economy)) getServer().getPluginManager().disablePlugin(this);
    }

    @Override
    public void onDisable() {
        stopping = true;
        if (windows != null) windows.shutdown();
        if (shortcut != null) shortcut.close();
        if (registration != null) registration.close();
        registration = null;
        getServer().getAsyncScheduler().cancelTasks(this);
        getServer().getGlobalRegionScheduler().cancelTasks(this);
        economy = null;
        api = null;
    }

    private void failed(Throwable error) {
        getLogger().log(Level.SEVERE, "市场未启用，请检查前置、配置和数据库。", cause(error));
        getServer().getPluginManager().disablePlugin(this);
    }

    boolean active() { return !stopping && isEnabled(); }

    private void global(Runnable action) {
        if (active())
            getServer().getGlobalRegionScheduler().execute(this, () -> {
                if (active()) action.run();
            });
    }

    void later(CommandSender sender, Runnable action) {
        if (!active()) return;
        if (sender instanceof Player p)
            p.getScheduler().execute(this, () -> {
                if (active() && p.isOnline()) action.run();
            }, null, 1L);
        else
            global(action);
    }

    void alert(Model.Alert notice) {
        if (!active()) return;
        var p = getServer().getPlayer(notice.player().id());
        if (p != null) later(p, () -> UiText.send(p, "市场", UiTone.INFO, notice.text()));
    }

    static Throwable cause(Throwable error) {
        while (error instanceof CompletionException && error.getCause() != null) error = error.getCause();
        return error;
    }

    Void report(Throwable error) {
        getLogger().log(Level.WARNING, "请核对市场记录，尚未确认的订单会沿用原流水。", cause(error));
        return null;
    }

    void problem(CommandSender target, Throwable error) {
        if (cause(error) instanceof MarketException known)
            UiText.send(target, "市场", UiTone.WARNING, known.getMessage());
        else {
            report(error);
            UiText.send(target, "市场", UiTone.DANGER, "暂时无法确认结果。请先查记录和领取箱，勿重复付款。");
        }
    }
}
