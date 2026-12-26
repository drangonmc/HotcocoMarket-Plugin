package cn.hotcoco.market;

import java.text.Normalizer;
import java.util.Locale;

/** 只把明确写给玩家看的业务提示带出后台。 */
final class MarketException extends RuntimeException {
    MarketException(String message) { super(message); }

    static void require(boolean valid, String message) {
        if (!valid) throw new MarketException(message);
    }

    static String clean(String input, int max, boolean optional) {
        String value = Normalizer.normalize(input.strip(), Normalizer.Form.NFKC);
        require(optional || !value.isBlank(), "内容不能为空。");
        require(value.codePointCount(0, value.length()) <= max, "最多填写 " + max + " 个字。");
        require(value.codePoints().noneMatch(c ->
                        Character.isISOControl(c) || c == '§' || Character.getType(c) == Character.FORMAT
                        || Character.getType(c) == Character.LINE_SEPARATOR
                        || Character.getType(c) == Character.PARAGRAPH_SEPARATOR),
            "请使用普通单行文字。");
        return value;
    }

    static String fold(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
    }
}
