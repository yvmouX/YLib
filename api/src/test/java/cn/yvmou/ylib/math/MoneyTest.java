package cn.yvmou.ylib.math;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static org.junit.jupiter.api.Assertions.*;

class MoneyTest {

    @Test
    void eliminatesClassicFloatingPointTraps() {
        // 经典 IEEE-754 陷阱：0.1 + 0.2 = 0.30000000000000004
        Money sum = Money.of(0.1).add(Money.of(0.2));
        assertEquals(Money.of(0.3), sum);
        assertEquals(30L, sum.toCents());
        assertEquals("0.3", sum.formatPlain());
        assertEquals("0.30", sum.formatFixed());

        // 19.99 * 3 = 59.97
        Money m = Money.parse("19.99").multiply(3);
        assertEquals(5997L, m.toCents());
        assertEquals("59.97", m.formatPlain());
    }

    @Test
    void roundsHalfUpAndRejectsNonFiniteOrOverflow() {
        // 20 * 0.72 * 1.45 = 20.88 -> roundToWhole = 21
        Money base = Money.ofUnits(20);
        Money after = base.multiplyRate(new BigDecimal("0.72")).multiplyRate(new BigDecimal("1.45"));
        assertEquals("20.88", after.formatPlain());
        assertEquals(Money.ofUnits(21), after.roundToWhole());

        // 0.005 HALF_UP -> 0.01
        assertEquals(1L, Money.of(new BigDecimal("0.005"), RoundingMode.HALF_UP).toCents());

        assertThrows(IllegalArgumentException.class, () -> Money.of(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Money.of(Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> Money.of(Double.NEGATIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> Money.parse("abc"));
        assertThrows(ArithmeticException.class, () -> Money.ofCents(Long.MAX_VALUE).add(Money.ofCents(1L)));
        assertThrows(ArithmeticException.class, () -> Money.ofUnits(Long.MAX_VALUE / 10L));
        assertThrows(ArithmeticException.class, () -> Money.ofUnits(1_000_000_000L).multiply(1_000_000_000L));
    }
}
