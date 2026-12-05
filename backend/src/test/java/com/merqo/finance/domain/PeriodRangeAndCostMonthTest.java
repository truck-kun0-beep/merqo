package com.merqo.finance.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.common.error.ErrorCodes;

/** Pure unit tests for {@link PeriodRange} and {@link CostMonth}. */
class PeriodRangeAndCostMonthTest {

    @Test
    @DisplayName("PeriodRange validates order and 366-day inclusive limit")
    void rangeOrderAndLimitValidation() {
        FinanceRuleException inverted =
                assertThrows(
                        FinanceRuleException.class,
                        () ->
                                new PeriodRange(
                                        LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 9)));
        assertEquals(ErrorCodes.INVALID_RANGE, inverted.getErrorCode());

        // Exact 366 days is allowed (leap year 2024: 2024-01-01 .. 2024-12-31 = 366 days).
        PeriodRange leapYear =
                new PeriodRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31));
        assertEquals(366, leapYear.inclusiveDays());
        assertTrue(leapYear.usesWeeklyTrend());

        // 367 days exceeds the limit.
        FinanceRuleException tooLarge =
                assertThrows(
                        FinanceRuleException.class,
                        () -> new PeriodRange(LocalDate.of(2024, 1, 1), LocalDate.of(2025, 1, 1)));
        assertEquals(ErrorCodes.RANGE_TOO_LARGE, tooLarge.getErrorCode());
    }

    @Test
    @DisplayName(
            "PeriodRange previous() returns preceding range of exact equal length and Dhaka UTC instants")
    void previousRangeAndDhakaInstants() {
        PeriodRange novMid =
                new PeriodRange(LocalDate.of(2026, 11, 10), LocalDate.of(2026, 11, 16));
        assertEquals(7, novMid.inclusiveDays());
        assertFalse(novMid.usesWeeklyTrend());
        assertEquals(
                new PeriodRange(LocalDate.of(2026, 11, 3), LocalDate.of(2026, 11, 9)),
                novMid.previous());

        // Dhaka midnight 2026-11-10 00:00 +06:00 == 2026-11-09T18:00:00Z.
        assertEquals(Instant.parse("2026-11-09T18:00:00Z"), novMid.startInstant());
        // Exclusive end 2026-11-17 00:00 +06:00 == 2026-11-16T18:00:00Z.
        assertEquals(Instant.parse("2026-11-16T18:00:00Z"), novMid.endExclusiveInstant());
    }

    @Test
    @DisplayName("PeriodRange computes month overlaps across month ends and leap February")
    void monthOverlapsAtMonthEndsAndLeapFeb() {
        PeriodRange range = new PeriodRange(LocalDate.of(2024, 1, 25), LocalDate.of(2024, 3, 5));
        List<PeriodRange.MonthOverlap> overlaps = range.monthOverlaps();

        assertEquals(3, overlaps.size());
        assertEquals(
                new PeriodRange.MonthOverlap(CostMonth.parse("2024-01"), 7, 31), overlaps.get(0));
        assertEquals(
                new PeriodRange.MonthOverlap(CostMonth.parse("2024-02"), 29, 29), overlaps.get(1));
        assertEquals(
                new PeriodRange.MonthOverlap(CostMonth.parse("2024-03"), 5, 31), overlaps.get(2));

        PeriodRange exact92 = new PeriodRange(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 1));
        assertEquals(92, exact92.inclusiveDays());
        assertFalse(exact92.usesWeeklyTrend());
    }

    @Test
    @DisplayName("CostMonth parses yyyy-MM, rejects malformed text, and performs month math")
    void costMonthParsingAndMath() {
        CostMonth feb2024 = CostMonth.parse("2024-02");
        assertEquals(LocalDate.of(2024, 2, 1), feb2024.firstDay());
        assertEquals(LocalDate.of(2024, 2, 29), feb2024.lastDay());
        assertEquals(29, feb2024.daysInMonth());
        assertEquals("2024-03", feb2024.plusMonths(1).toString());
        assertEquals("2024-01", feb2024.minusMonths(1).toString());

        for (String bad : new String[] {"", "2026-1", "2026-13", "2026/11", "nov-2026"}) {
            FinanceRuleException ex =
                    assertThrows(FinanceRuleException.class, () -> CostMonth.parse(bad));
            assertEquals(ErrorCodes.COST_MONTH_INVALID, ex.getErrorCode());
        }
        assertThrows(FinanceRuleException.class, () -> CostMonth.parse(null));

        Clock clock = Clock.fixed(Instant.parse("2026-11-15T19:00:00Z"), ZoneOffset.UTC);
        // 19:00Z on Nov 15 is 01:00 Nov 16 in Dhaka (+06:00).
        PeriodRange mtd = PeriodRange.currentMonthToDate(clock);
        assertEquals(new PeriodRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 16)), mtd);
    }
}
