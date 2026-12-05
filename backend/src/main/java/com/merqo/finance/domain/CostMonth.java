package com.merqo.finance.domain;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

import com.merqo.common.error.ErrorCodes;

/**
 * Dhaka calendar month representation ({@code YYYY-MM}) for cost entries, schedules, and rules.
 *
 * <p>Responsibility: parse and validate month identifiers, expose month start/end/day counts, and
 * perform safe month arithmetic.
 *
 * <p>OOP concept: <b>Value Object (Record)</b> — immutable, self-validating wrapper over {@link
 * YearMonth}.
 *
 * @param yearMonth underlying year-month value
 */
public record CostMonth(YearMonth yearMonth) implements Comparable<CostMonth> {

    private static final Pattern STRICT_PATTERN = Pattern.compile("^\\d{4}-\\d{2}$");

    public CostMonth {
        if (yearMonth == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_MONTH_INVALID, "Cost month is required.");
        }
    }

    /**
     * Parses strict {@code yyyy-MM} month text (e.g. {@code "2026-11"}).
     *
     * @param raw month text
     * @return parsed {@link CostMonth}
     */
    public static CostMonth parse(String raw) {
        if (raw == null || !STRICT_PATTERN.matcher(raw.trim()).matches()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_MONTH_INVALID,
                    "Cost month must use YYYY-MM format (for example 2026-11).");
        }
        try {
            return new CostMonth(YearMonth.parse(raw.trim()));
        } catch (DateTimeParseException ex) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_MONTH_INVALID,
                    "Cost month is not a valid calendar month: " + raw);
        }
    }

    /**
     * Returns the {@link CostMonth} containing {@code date}.
     *
     * @param date business date
     * @return calendar month
     */
    public static CostMonth of(LocalDate date) {
        if (date == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_MONTH_INVALID, "Date must not be null.");
        }
        return new CostMonth(YearMonth.from(date));
    }

    /** First calendar day of the month (stored in database {@code DATE} columns). */
    public LocalDate firstDay() {
        return yearMonth.atDay(1);
    }

    /** Last calendar day of the month. */
    public LocalDate lastDay() {
        return yearMonth.atEndOfMonth();
    }

    /** Total number of calendar days in the month (28, 29, 30, or 31). */
    public int daysInMonth() {
        return yearMonth.lengthOfMonth();
    }

    /** Adds signed months and returns the resulting {@link CostMonth}. */
    public CostMonth plusMonths(int months) {
        return new CostMonth(yearMonth.plusMonths(months));
    }

    /** Subtracts signed months and returns the resulting {@link CostMonth}. */
    public CostMonth minusMonths(int months) {
        return new CostMonth(yearMonth.minusMonths(months));
    }

    public boolean isBefore(CostMonth other) {
        return yearMonth.isBefore(other.yearMonth);
    }

    public boolean isAfter(CostMonth other) {
        return yearMonth.isAfter(other.yearMonth);
    }

    @Override
    public int compareTo(CostMonth other) {
        return yearMonth.compareTo(other.yearMonth);
    }

    @Override
    public String toString() {
        return yearMonth.toString();
    }
}
