package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.function.Function;

import com.merqo.common.money.Money;

/**
 * Prorates monthly calendar-month costs across arbitrary Dhaka business date ranges.
 *
 * <p>Responsibility: multiply each month's cost by {@code daysInRange / daysInMonth}, rounded
 * {@link RoundingMode#HALF_UP} per cell per month, and sum across overlapping months.
 *
 * <p>OOP concept: <b>Pure Function</b> — stateless, deterministic monetary calculation.
 */
public final class CostProrator {

    private CostProrator() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Prorates one monthly cost amount for an overlap within that month.
     *
     * @param monthlyAmount full calendar month cost (never {@code null})
     * @param daysInRange overlapping days inside that month (&gt;= 0)
     * @param daysInMonth total calendar days in that month (&gt;= 1)
     * @return prorated amount rounded {@code HALF_UP} to 2 decimal places
     */
    public static Money prorateMonth(Money monthlyAmount, int daysInRange, int daysInMonth) {
        if (monthlyAmount == null) {
            throw new IllegalArgumentException("monthlyAmount must not be null.");
        }
        if (daysInRange < 0 || daysInMonth <= 0 || daysInRange > daysInMonth) {
            throw new IllegalArgumentException(
                    "Invalid month overlap days: " + daysInRange + "/" + daysInMonth);
        }
        if (daysInRange == 0 || monthlyAmount.isZero()) {
            return Money.ZERO;
        }
        if (daysInRange == daysInMonth) {
            return monthlyAmount;
        }
        BigDecimal raw =
                monthlyAmount
                        .amount()
                        .multiply(BigDecimal.valueOf(daysInRange))
                        .divide(BigDecimal.valueOf(daysInMonth), Money.SCALE, RoundingMode.HALF_UP);
        return Money.of(raw);
    }

    /**
     * Computes total prorated cost across all calendar months overlapping {@code range}.
     *
     * @param range reporting period
     * @param monthlyAmountLookup resolver returning full monthly amount for each month
     * @return total prorated cost across the period
     */
    public static Money prorateRange(
            PeriodRange range, Function<CostMonth, Money> monthlyAmountLookup) {
        Money total = Money.ZERO;
        for (PeriodRange.MonthOverlap overlap : range.monthOverlaps()) {
            Money monthAmount = monthlyAmountLookup.apply(overlap.month());
            total =
                    total.plus(
                            prorateMonth(
                                    monthAmount, overlap.daysInRange(), overlap.daysInMonth()));
        }
        return total;
    }
}
