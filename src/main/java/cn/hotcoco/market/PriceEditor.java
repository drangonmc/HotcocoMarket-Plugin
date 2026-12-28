package cn.hotcoco.market;

/** 金额只按最小货币单位计算，使用上限前先检查加法是否可能溢出。 */
final class PriceEditor {
    private PriceEditor() {}

    static long adjust(long value, int direction, int step, int factor, long unit, long min, long max) {
        long delta = Math.multiplyExact((long) step * factor, unit);
        if (direction > 0) return Math.clamp(value > max - delta ? max : value + delta, min, max);
        return Math.clamp(value - delta, min, max);
    }
}
