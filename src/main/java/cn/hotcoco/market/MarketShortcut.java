package cn.hotcoco.market;

import org.bukkit.command.*;
import org.bukkit.plugin.Plugin;
import java.util.List;

/** 同一发送者、同一权限、同一套帮助和补全。其他插件先注册时不抢占。 */
final class MarketShortcut extends Command implements PluginIdentifiableCommand, AutoCloseable {
    private final HotcocoMarket plugin;
    private final PluginCommand root;
    private final CommandMap map;
    private static final String NAMESPACE = "hotcocomarket";

    MarketShortcut(HotcocoMarket plugin) {
        super("market", "热可可玩家市场", "/market [子指令]", List.of());
        this.plugin = plugin;
        this.map = plugin.getServer().getCommandMap();
        this.root = plugin.getServer().getPluginCommand("hotcoco");
        setPermission("hotcocomarket.use");
        if (root == null || !root.getPlugin().getName().equals("HotcocoAPI"))
            throw new IllegalStateException("未找到 HotcocoAPI 的统一入口。");
        if (map.getCommand("market") != null || map.getCommand(NAMESPACE + ":market") != null
            || !map.register(NAMESPACE, this)) {
            close();
            plugin.getLogger().warning("/market 已被占用，保留已有入口。市场仍可用 /hotcoco market 打开。");
        }
    }

    static String[] forward(String[] input) {
        var args = new String[input.length + 1];
        args[0] = "market";
        System.arraycopy(input, 0, args, 1, input.length);
        return args;
    }

    @Override public Plugin getPlugin() { return plugin; }
    @Override public boolean execute(CommandSender sender, String label, String[] args) {
        if (plugin.active() && root.getPlugin().isEnabled() && testPermission(sender))
            root.execute(sender, "hotcoco", forward(args));
        return true;
    }
    @Override public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
        return plugin.active() && root.getPlugin().isEnabled() && testPermissionSilent(sender)
            ? root.tabComplete(sender, "hotcoco", forward(args)) : List.of();
    }
    @Override public void close() {
        map.getKnownCommands().remove("market", this);
        map.getKnownCommands().remove(NAMESPACE + ":market", this);
        unregister(map);
    }
}
