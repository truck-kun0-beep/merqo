package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

import com.merqo.common.money.Money;

/**
 * Compares a metric in the current period against the equal-length preceding period.
 *
 * <p>Responsibility: calculate absolute delta and percentage change against the previous period,
 * returning {@code null} percent change when the previous period base is zero.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable comparison tuple.
 *
 * @param current current period amount
 * @param previous previous period amount
 * @param delta {@code current - previous}
 * @param percentChange {@code delta / |previous| * 100}, or {@code null} when previous is zero
 */
public record PeriodComparison(
        Money current, Money previous, Money delta, BigDecimal percentChange) {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    /**
     * Computes a {@link PeriodComparison} from current and previous {@link Money} values.
     *
     * @param current current period figure
     * @param previous preceding period figure
     * @return comparison object
     */
    public static PeriodComparison of(Money current, Money previous) {
        Money cur = current == null ? Money.ZERO : current;
        Money prev = previous == null ? Money.ZERO : previous;
        Money delta = cur.minus(prev);
        BigDecimal pct =
                prev.isZero()
                        ? null
                        : delta.amount()
                                .multiply(ONE_HUNDRED)
                                .divide(prev.amount().abs(), Money.SCALE, RoundingMode.HALF_UP);
        return new PeriodComparison(cur, prev, delta, pct);
    }
}
