package com.merqo.finance.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.time.BusinessTime;

/**
 * Inclusive range of {@code Asia/Dhaka} calendar days used for reporting and profit calculation.
 *
 * <p>Responsibility: enforce chronological validity and the 366-day upper bound, compute the
 * equal-length preceding period, compute per-month day overlaps, and convert inclusive Dhaka dates
 * to half-open UTC query bounds {@code [startInstant, endExclusiveInstant)}.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable, self-validating domain primitive.
 *
 * @param from inclusive start business date (Asia/Dhaka)
 * @param to inclusive end business date (Asia/Dhaka)
 */
public record PeriodRange(LocalDate from, LocalDate to) {

    /** Maximum number of inclusive Dhaka days permitted in one query. */
    public static final int MAX_DAYS = 366;

    /** Day count threshold above which dashboard trends group weekly instead of daily. */
    public static final int WEEKLY_GROUPING_ABOVE_DAYS = 92;

    public PeriodRange {
        if (from == null || to == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.INVALID_RANGE, "Both from and to dates are required.");
        }
        if (to.isBefore(from)) {
            throw FinanceRuleException.validation(
                    ErrorCodes.INVALID_RANGE,
                    "The start date (" + from + ") must not be after the end date (" + to + ").");
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        if (days > MAX_DAYS) {
            throw FinanceRuleException.validation(
                    ErrorCodes.RANGE_TOO_LARGE,
                    "Date range cannot exceed "
                            + MAX_DAYS
                            + " Dhaka days (requested "
                            + days
                            + ").");
        }
    }

    /**
     * Builds the default range for the current Dhaka month (from the 1st of the month through
     * today).
     *
     * @param clock injected clock
     * @return current month-to-date range
     */
    public static PeriodRange currentMonthToDate(Clock clock) {
        LocalDate today = BusinessTime.today(clock);
        return new PeriodRange(today.withDayOfMonth(1), today);
    }

    /**
     * Number of inclusive Dhaka calendar days covered by this range (at least 1).
     *
     * @return inclusive day count
     */
    public long inclusiveDays() {
        return ChronoUnit.DAYS.between(from, to) + 1;
    }

    /**
     * Returns the immediately preceding range of equal length.
     *
     * @return preceding {@link PeriodRange}
     */
    public PeriodRange previous() {
        long days = inclusiveDays();
        return new PeriodRange(from.minusDays(days), from.minusDays(1));
    }

    /**
     * Whether charts for this range should aggregate weekly instead of daily (above 92 days).
     *
     * @return {@code true} when {@code inclusiveDays() > 92}
     */
    public boolean usesWeeklyTrend() {
        return inclusiveDays() > WEEKLY_GROUPING_ABOVE_DAYS;
    }

    /**
     * Returns the overlap of this range with every Dhaka calendar month it touches, in order.
     *
     * @return ordered list of month overlaps
     */
    public List<MonthOverlap> monthOverlaps() {
        List<MonthOverlap> overlaps = new ArrayList<>();
        CostMonth cursor = CostMonth.of(from);
        CostMonth endMonth = CostMonth.of(to);
        while (!cursor.isAfter(endMonth)) {
            LocalDate overlapStart = from.isAfter(cursor.firstDay()) ? from : cursor.firstDay();
            LocalDate overlapEnd = to.isBefore(cursor.lastDay()) ? to : cursor.lastDay();
            int daysInRange = (int) (ChronoUnit.DAYS.between(overlapStart, overlapEnd) + 1);
            overlaps.add(new MonthOverlap(cursor, daysInRange, cursor.daysInMonth()));
            cursor = cursor.plusMonths(1);
        }
        return List.copyOf(overlaps);
    }

    /**
     * Inclusive UTC start instant corresponding to {@code 00:00:00 Asia/Dhaka} on {@link #from()}.
     *
     * @return UTC instant
     */
    public Instant startInstant() {
        return BusinessTime.startOfBusinessDay(from);
    }

    /**
     * Exclusive UTC end instant corresponding to {@code 00:00:00 Asia/Dhaka} on {@code to + 1}.
     *
     * @return UTC instant
     */
    public Instant endExclusiveInstant() {
        return BusinessTime.endOfBusinessDay(to);
    }

    /**
     * Overlap between a {@link PeriodRange} and one calendar month.
     *
     * @param month calendar month
     * @param daysInRange overlapping days inside that month
     * @param daysInMonth total calendar days in that month
     */
    public record MonthOverlap(CostMonth month, int daysInRange, int daysInMonth) {}
}
