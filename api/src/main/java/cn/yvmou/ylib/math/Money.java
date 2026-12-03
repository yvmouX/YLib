package cn.yvmou.ylib.math;

import org.jetbrains.annotations.NotNull;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * 金融级高精度货币值对象（不可变、线程安全、精确到分 / 2 位小数）。
 * <p>
 * 内部以最小货币单位「分（cents，{@code 1 元 = 100 分}）」存储为 {@code long}，
 * 所有加减乘除与倍率运算均采用 {@link BigDecimal} 与溢出安全算术（{@link Math#addExact}、
 * {@link Math#subtractExact}、{@link Math#multiplyExact}），彻底杜绝 IEEE-754 浮点误差、
 * {@code NaN}/{@code Infinity} 污染与整数溢出刷钱漏洞。
 */
public final class Money implements Comparable<Money> {

    /** 货币小数位数（2 位 = 分）。 */
    public static final int SCALE = 2;

    /** 1 元对应的分数。 */
    public static final long CENTS_PER_UNIT = 100L;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(CENTS_PER_UNIT);
    private static final BigDecimal MAX_CENTS_BD = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal MIN_CENTS_BD = BigDecimal.valueOf(Long.MIN_VALUE);

    /** 零元常量。 */
    public static final Money ZERO = new Money(0L);

    /** 1 元常量。 */
    public static final Money ONE = new Money(CENTS_PER_UNIT);

    private final long cents;

    private Money(long cents) {
        this.cents = cents;
    }

    // ==================== 构造工厂 ====================

    /** 按最小单位「分」构造。 */
    @NotNull
    public static Money ofCents(long cents) {
        if (cents == 0L) {
            return ZERO;
        }
        if (cents == CENTS_PER_UNIT) {
            return ONE;
        }
        return new Money(cents);
    }

    /** 按整数元构造（带溢出检查）。 */
    @NotNull
    public static Money ofUnits(long units) {
        return ofCents(Math.multiplyExact(units, CENTS_PER_UNIT));
    }

    /** 按 {@link BigDecimal} 构造，默认四舍五入（{@link RoundingMode#HALF_UP}）至 2 位小数。 */
    @NotNull
    public static Money of(@NotNull BigDecimal amount) {
        return of(amount, RoundingMode.HALF_UP);
    }

    /** 按 {@link BigDecimal} 与指定舍入模式构造（带范围溢出检查）。 */
    @NotNull
    public static Money of(@NotNull BigDecimal amount, @NotNull RoundingMode roundingMode) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(roundingMode, "roundingMode");
        BigDecimal scaledCents = amount.multiply(HUNDRED).setScale(0, roundingMode);
        if (scaledCents.compareTo(MAX_CENTS_BD) > 0 || scaledCents.compareTo(MIN_CENTS_BD) < 0) {
            throw new ArithmeticException("Money overflow: " + amount.toPlainString());
        }
        return ofCents(scaledCents.longValueExact());
    }

    /**
     * 按 {@code double} 构造：严格拒绝 {@code NaN} / {@code Infinity}，
     * 使用 {@link BigDecimal#valueOf(double)} 避免二进制浮点尾数误差。
     */
    @NotNull
    public static Money of(double amount) {
        if (!Double.isFinite(amount)) {
            throw new IllegalArgumentException("Money amount must be finite, got: " + amount);
        }
        return of(BigDecimal.valueOf(amount));
    }

    /** 解析十进制数字字符串（拒绝空白、科学计数极端溢出与非法字符）。 */
    @NotNull
    public static Money parse(@NotNull String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Money string is null");
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Money string is blank");
        }
        try {
            return of(new BigDecimal(trimmed));
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid money string: " + raw, ex);
        }
    }

    // ==================== 精确算术 ====================

    @NotNull
    public Money add(@NotNull Money other) {
        Objects.requireNonNull(other, "other");
        return ofCents(Math.addExact(this.cents, other.cents));
    }

    @NotNull
    public Money subtract(@NotNull Money other) {
        Objects.requireNonNull(other, "other");
        return ofCents(Math.subtractExact(this.cents, other.cents));
    }

    @NotNull
    public Money multiply(int quantity) {
        return multiply((long) quantity);
    }

    @NotNull
    public Money multiply(long quantity) {
        return ofCents(Math.multiplyExact(this.cents, quantity));
    }

    /** 乘以精确倍率（{@link RoundingMode#HALF_UP} 保留至 2 位小数）。 */
    @NotNull
    public Money multiplyRate(@NotNull BigDecimal multiplier) {
        return multiplyRate(multiplier, RoundingMode.HALF_UP);
    }

    @NotNull
    public Money multiplyRate(@NotNull BigDecimal multiplier, @NotNull RoundingMode roundingMode) {
        Objects.requireNonNull(multiplier, "multiplier");
        Objects.requireNonNull(roundingMode, "roundingMode");
        return of(toBigDecimal().multiply(multiplier), roundingMode);
    }

    /** 取整元（HALF_UP）。 */
    @NotNull
    public Money roundToWhole() {
        BigDecimal whole = toBigDecimal().setScale(0, RoundingMode.HALF_UP);
        return of(whole, RoundingMode.UNNECESSARY);
    }

    @NotNull
    public Money negate() {
        return ofCents(Math.negateExact(this.cents));
    }

    @NotNull
    public Money abs() {
        return this.cents < 0L ? negate() : this;
    }

    @NotNull
    public Money max(@NotNull Money other) {
        Objects.requireNonNull(other, "other");
        return this.cents >= other.cents ? this : other;
    }

    @NotNull
    public Money min(@NotNull Money other) {
        Objects.requireNonNull(other, "other");
        return this.cents <= other.cents ? this : other;
    }

    // ==================== 查询与格式化 ====================

    public long toCents() {
        return cents;
    }

    @NotNull
    public BigDecimal toBigDecimal() {
        return BigDecimal.valueOf(cents, SCALE);
    }

    /**
     * 转为供外部经济 API（如 Vault）使用的 {@code double}。
     * 注意：仅在对接外部 API 边界调用，内部计算严禁使用 {@code double}。
     */
    public double toDouble() {
        return toBigDecimal().doubleValue();
    }

    public boolean isZero() {
        return cents == 0L;
    }

    public boolean isPositive() {
        return cents > 0L;
    }

    public boolean isNegative() {
        return cents < 0L;
    }

    public boolean isGreaterThanOrEqual(@NotNull Money other) {
        return this.cents >= Objects.requireNonNull(other, "other").cents;
    }

    /** 去尾零的简洁字符串：如 {@code 20.00 -> "20"}，{@code 12.50 -> "12.5"}，{@code 12.35 -> "12.35"}。 */
    @NotNull
    public String formatPlain() {
        if (cents == 0L) {
            return "0";
        }
        return toBigDecimal().stripTrailingZeros().toPlainString();
    }

    /** 固定两位小数字符串：如 {@code "20.00"}。 */
    @NotNull
    public String formatFixed() {
        return toBigDecimal().toPlainString();
    }

    @Override
    public int compareTo(@NotNull Money other) {
        return Long.compare(this.cents, Objects.requireNonNull(other, "other").cents);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Money)) {
            return false;
        }
        return this.cents == ((Money) o).cents;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(cents);
    }

    @Override
    public String toString() {
        return formatPlain();
    }
}
