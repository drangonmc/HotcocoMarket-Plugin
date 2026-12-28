package cn.hotcoco.market;

import cn.hotcoco.economy.api.Currency;
import org.bukkit.configuration.file.YamlConfiguration;

import java.math.BigDecimal;
import java.nio.file.*;
import java.util.Map;
import java.util.function.Function;

import static cn.hotcoco.market.MarketException.require;
import static java.nio.file.StandardCopyOption.*;

/** 管理菜单允许改动的字段白名单。提交先验证整份配置，再备份、替换并切换运行中的规则。 */
final class RuleEditor {
    private RuleEditor() {}
    enum Setting {
        MODE("计税方式", "tax.mode", r -> r.tax().floating() ? "浮动" : "固定"),
        FIXED("固定税率 %", "tax.fixed-percent", r -> percent(r.tax().fixed())),
        BASE("浮动起点 %", "tax.floating.base-percent", r -> percent(r.tax().base())),
        STEP("每档增加 %", "tax.floating.step-percent", r -> percent(r.tax().step())),
        CAP("浮动上限 %", "tax.floating.cap-percent", r -> percent(r.tax().cap())),
        SALES("每档成交笔数", "tax.floating.sales-per-step", r -> "" + r.tax().every()),
        WINDOW("统计时长（分钟）", "tax.floating.window-minutes", r -> "" + r.tax().window()),
        CREATE("开店费", "shop.create", r -> amount(r, r.createFee())),
        RENAME("改名费", "shop.rename", r -> amount(r, r.renameFee())),
        PARTNERS("合伙人上限（0 至 5）", "shop.partners", r -> "" + r.partners()),
        MAX_LISTINGS("每人上架上限", "listing.limit-per-player", r -> "" + r.maxListings()),
        HOURS("一口价保留小时", "listing.duration-hours", r -> "" + r.hours()),
        AUCTIONS("允许发起新拍卖", "auction.enabled", r -> r.auctions() ? "开启" : "关闭"),
        BID_STEP("最低加价", "auction.bid-step", r -> amount(r, r.step())),
        PUBLISH_FEE("上架费", "listing.publish-fee", r -> amount(r, r.publishFee())),
        RENEW_FEE("延期费", "listing.renew-fee", r -> amount(r, r.renewFee())),
        FIXED_HOURS("固定拍卖小时（1 或 2）", "auction.fixed-hours", r -> Integer.toString(r.minutes() / 60));

        final String title;
        final String path;
        final Function<Rules, String> display;
        Setting(String title, String path, Function<Rules, String> display) {
            this.title = title;
            this.path = path;
            this.display = display;
        }

        Object parse(Rules current, String typed) {
            if (this == MODE) return current.tax().floating() ? "fixed" : "floating";
            if (this == AUCTIONS) return !current.auctions();
            require(typed.matches("[0-9]{1,16}(?:[.][0-9]{1,6})?"), "请输入非负数字，百分比不用写 %。");
            return switch (this) {
                case FIXED, BASE, STEP, CAP, CREATE, RENAME, BID_STEP, PUBLISH_FEE, RENEW_FEE -> typed;
                default -> {
                    require(typed.matches("[0-9]{1,8}"), "请输入正整数或零。");
                    yield Integer.parseInt(typed);
                }
            };
        }

        private static String amount(Rules r, long value) {
            return BigDecimal.valueOf(value, r.coin().decimals()).toPlainString();
        }
        private static String percent(int rate) {
            return BigDecimal.valueOf(rate, 2).stripTrailingZeros().toPlainString();
        }
    }

    record Change(Setting setting, Rules before, Object value) {
        String label() {
            return switch (setting) {
                case MODE -> value.equals("fixed") ? "固定" : "浮动";
                case AUCTIONS -> value.equals(true) ? "开启" : "关闭";
                default -> value.toString();
            };
        }
    }

    static Rules save(Path file, Map<String, Currency> currencies, Rules current, Change change) throws Exception {
        String original = Files.readString(file);
        var config = new YamlConfiguration();
        config.loadFromString(original);
        require(change.before().equals(current) && Rules.load(config, currencies).equals(current),
            "配置已变化，请先重载并重新打开设置。");
        config.set(change.setting().path, change.value());
        Rules next = Rules.load(config, currencies);
        require(!next.equals(current), "这个设置没有改变。");
        String updated = config.saveToString();
        var verify = new YamlConfiguration();
        verify.loadFromString(updated);
        require(next.equals(Rules.load(verify, currencies)), "配置写入校验失败，原设置未改动。");
        Path temp = Files.createTempFile(file.getParent(), "market-", ".tmp");
        try {
            Files.writeString(temp, updated);
            require(Files.readString(file).equals(original), "其他人正在修改配置，请先重载。");
            Files.copy(file, file.resolveSibling("config.before-menu.yml"), REPLACE_EXISTING);
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
        return next;
    }
}
