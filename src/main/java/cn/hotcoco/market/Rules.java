package cn.hotcoco.market;

import cn.hotcoco.economy.api.Currency;
import org.bukkit.configuration.file.YamlConfiguration;

import java.math.BigDecimal;
import java.util.*;

import static cn.hotcoco.market.MarketException.require;

/** 一次加载一整套不可变规则。所有价格是整数最小单位，税率按万分之一保存。 */
record Rules(Currency coin, long createFee, long renameFee, int partners, int inviteHours, int maxListings,
    long minimum, long maximum, int hours, int maxBytes, Set<String> denied, boolean auctions, int minutes,
    long step, Tax tax, Map<String, String> names, long publishFee, long renewFee) {
    record Tax(boolean floating, int fixed, int window, int base, int every, int step, int cap) {
        int rate(long sales) {
            if (!floating) return fixed;
            return (int) Math.min(cap, base + Math.min(10000L, sales / every) * step);
        }
        static long fee(long price, int rate) { return price / 10000 * rate + price % 10000 * rate / 10000; }
        static String percent(int rate) {
            return BigDecimal.valueOf(rate, 2).stripTrailingZeros().toPlainString() + "%";
        }
    }

    String money(long value) {
        return BigDecimal.valueOf(value, coin.decimals()).setScale(Math.max(2, coin.decimals())).toPlainString()
            + " " + (coin.id().equals("coin") ? "金币" : coin.name());
    }

    long lifetime(boolean auction) { return auction ? minutes * 60000L : hours * 3600000L; }

    long charge(long price, boolean demand) {
        require(!demand || price <= coin.maximum() - publishFee, "收购总价和上架费合计超过钱包上限。");
        return demand ? price + publishFee : publishFee;
    }

    long parse(String value) {
        try {
            long amount = coin.parse(value.strip());
            checkPrice(amount);
            return amount;
        } catch (IllegalArgumentException ex) {
            throw new MarketException("金额有误，请填数字，最多 " + coin.decimals() + " 位小数。");
        }
    }

    void checkPrice(long amount) {
        require(
            amount >= minimum && amount <= maximum, "总价应在 " + money(minimum) + " 到 " + money(maximum) + " 之间。");
    }

    static Rules load(YamlConfiguration config, Map<String, Currency> currencies) {
        var c = new Reader(config);
        Currency coin = currencies.get(c.text("currency"));
        require(coin != null && coin.transferable(), "须指定钱包中允许流通的币种。");
        var mode = c.text("tax.mode");
        require(Set.of("fixed", "floating").contains(mode), "tax.mode 仅支持 fixed 或 floating。");
        var f = "tax.floating.";
        var tax = new Tax(mode.equals("floating"), c.percent("tax.fixed-percent"),
            c.number(f + "window-minutes", 1, 525600), c.percent(f + "base-percent"),
            c.number(f + "sales-per-step", 1, 1000000), c.percent(f + "step-percent"), c.percent(f + "cap-percent"));
        require(tax.cap >= tax.base, "浮动税上限不能低于起始税率。");
        long min = c.amount(coin, "listing.price-min"), max = c.amount(coin, "listing.price-max");
        long step = c.amount(coin, "auction.bid-step");
        require(min > 0 && max >= min && step > 0, "请检查价格范围和拍卖加价。");
        int fixedHours = config.contains("auction.fixed-hours") ? c.number("auction.fixed-hours", 1, 2)
            : config.getInt("auction.default-minutes", 60) == 120 ? 2 : 1;
        long publish = config.contains("listing.publish-fee") ? c.amount(coin, "listing.publish-fee") : coin.parse("1");
        long renew = config.contains("listing.renew-fee") ? c.amount(coin, "listing.renew-fee") : coin.parse("1");
        require(publish > 0 && renew > 0, "上架费与延期费必须大于零。");
        require(config.isBoolean("auction.enabled") && config.isList("listing.denied-materials"),
            "请检查拍卖开关和禁售清单。");
        var denied = new HashSet<String>();
        for (String material : config.getStringList("listing.denied-materials"))
            denied.add(material.toUpperCase(Locale.ROOT));
        var names = new HashMap<String, String>();
        var section = config.getConfigurationSection("names");
        if (section != null)
            for (String key : section.getKeys(false))
                names.put(key.toUpperCase(Locale.ROOT), MarketException.clean(section.getString(key, ""), 32, false));
        return new Rules(coin, c.amount(coin, "shop.create"), c.amount(coin, "shop.rename"),
            c.number("shop.partners", 0, 5), c.number("shop.invite-hours", 1, 720),
            c.number("listing.limit-per-player", 1, 500), min, max, c.number("listing.duration-hours", 1, 8760),
            c.number("listing.maximum-bytes", 1024, 65535), Set.copyOf(denied), config.getBoolean("auction.enabled"),
            fixedHours * 60, step, tax, Map.copyOf(names), publish, renew);
    }

    private record Reader(YamlConfiguration config) {
        String text(String key) {
            String value = config.getString(key, "").strip();
            require(!value.isEmpty() && value.length() <= 40, "请检查设置 " + key);
            return value;
        }
        int number(String key, int min, int max) {
            int value = config.getInt(key);
            require(
                config.isInt(key) && value >= min && value <= max, key + " 应为 " + min + " 到 " + max + " 的整数。");
            return value;
        }
        int percent(String key) {
            try {
                var text = text(key);
                require(text.matches("[0-9]{1,3}(?:[.][0-9]{1,2})?"), key + " 必须是最多两位小数的非负百分数。");
                int value = new BigDecimal(text).movePointRight(2).intValueExact();
                require(value >= 0 && value < 10000, key + " 应在 0 到 99.99 之间。");
                return value;
            } catch (ArithmeticException | NumberFormatException bad) {
                throw new MarketException(key + " 最多保留两位小数。");
            }
        }
        long amount(Currency coin, String key) {
            try {
                long value = coin.parse(text(key));
                require(value <= coin.maximum(), key + " 超过钱包上限。");
                return value;
            } catch (IllegalArgumentException ex) {
                throw new MarketException("请核对金额 " + key);
            }
        }
    }
}
