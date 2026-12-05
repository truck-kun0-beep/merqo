package com.merqo.finance.domain.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.common.csv.CsvWriter;
import com.merqo.common.money.Money;
import com.merqo.orders.domain.OrderStatus;

/** Pure unit tests for all Phase 8 Insight policy classes and {@link CsvWriter}. */
class FinancePoliciesAndCsvTest {

    @Test
    @DisplayName("DeadStockPolicy evaluates age since first receipt and days since last sale")
    void deadStockBoundaries() {
        // 2026-11-30 12:00Z == 2026-11-30 18:00 Dhaka
        Clock clock = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);
        LocalDate sixtyOneDaysAgo = LocalDate.of(2026, 9, 30);
        LocalDate sixtyDaysAgo = LocalDate.of(2026, 10, 1);

        // First received 61 days ago, never sold -> dead stock
        assertTrue(DeadStockPolicy.isDeadStock(5, sixtyOneDaysAgo, null, 60, clock));
        // First received exactly 60 days ago (not longer ago than 60) -> false
        assertFalse(DeadStockPolicy.isDeadStock(5, sixtyDaysAgo, null, 60, clock));
        // Received 90 days ago, sold 60 days ago -> true; sold 59 days ago -> false
        assertTrue(
                DeadStockPolicy.isDeadStock(5, LocalDate.of(2026, 9, 1), sixtyDaysAgo, 60, clock));
        assertFalse(
                DeadStockPolicy.isDeadStock(
                        5, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 2), 60, clock));
        // Zero stock -> false
        assertFalse(DeadStockPolicy.isDeadStock(0, sixtyOneDaysAgo, null, 60, clock));
    }

    @Test
    @DisplayName("OverstockPolicy boundaries with moving and non-moving SKUs")
    void overstockBoundaries() {
        // With 10 sold in 30d and reorder 5: needs > max(10*3=30) and > 10 -> 31 true, 30 false
        assertTrue(OverstockPolicy.isOverstocked(31, 5, 10));
        assertFalse(OverstockPolicy.isOverstocked(30, 5, 10));
        // With 0 sales and reorder 5 -> floor max(15, 20) = 20 -> 21 true, 20 false
        assertTrue(OverstockPolicy.isOverstocked(21, 5, 0));
        assertFalse(OverstockPolicy.isOverstocked(20, 5, 0));
    }

    @Test
    @DisplayName("MarginDropPolicy enforces unit floor and strict > point drop")
    void marginDropBoundaries() {
        assertFalse(
                MarginDropPolicy.isMarginDropping(
                        new BigDecimal("20.00"),
                        new BigDecimal("25.00"),
                        5,
                        5,
                        new BigDecimal("5"),
                        5)); // exact 5.00 drop not > 5
        assertTrue(
                MarginDropPolicy.isMarginDropping(
                        new BigDecimal("19.99"),
                        new BigDecimal("25.00"),
                        5,
                        5,
                        new BigDecimal("5"),
                        5));
        // Too few units in previous period -> false
        assertFalse(
                MarginDropPolicy.isMarginDropping(
                        new BigDecimal("10.00"),
                        new BigDecimal("30.00"),
                        5,
                        4,
                        new BigDecimal("5"),
                        5));
    }

    @Test
    @DisplayName("ExpenseGrowthPolicy and WeakBranchPolicy boundaries")
    void weakBranchAndExpenseGrowthBoundaries() {
        // Expenses up 20% (1000 -> 1200), sales up 10% (2000 -> 2200), threshold 10% -> true
        assertTrue(
                ExpenseGrowthPolicy.isExpenseOutpacingSales(
                        Money.of(1200),
                        Money.of(1000),
                        Money.of(2200),
                        Money.of(2000),
                        new BigDecimal("10")));
        // Expenses up 20%, sales up 25% -> sales faster -> false
        assertFalse(
                ExpenseGrowthPolicy.isExpenseOutpacingSales(
                        Money.of(1200),
                        Money.of(1000),
                        Money.of(2500),
                        Money.of(2000),
                        new BigDecimal("10")));
        // Below average branch profit -> WeakBranch true even without expense surge
        assertTrue(
                WeakBranchPolicy.isWeakBranch(
                        Money.of(400),
                        Money.of(450),
                        Money.of(100),
                        Money.of(100),
                        Money.of(1000),
                        Money.of(1000),
                        new BigDecimal("10")));
    }

    @Test
    @DisplayName("OrderFollowUpPolicy flags stale unconfirmed orders and due follow-ups")
    void orderFollowUpBoundaries() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-20T12:00:00Z"), ZoneOffset.UTC);

        // Exactly 2 hours old -> false; 2 hours + 1 second old -> true
        assertFalse(
                OrderFollowUpPolicy.needsFollowUp(
                        OrderStatus.PENDING_CONFIRMATION,
                        Instant.parse("2026-11-20T10:00:00Z"),
                        null,
                        2,
                        clock));
        assertTrue(
                OrderFollowUpPolicy.needsFollowUp(
                        OrderStatus.PENDING_CONFIRMATION,
                        Instant.parse("2026-11-20T09:59:59Z"),
                        null,
                        2,
                        clock));
        // Due follow-up at exact now -> true
        assertTrue(
                OrderFollowUpPolicy.needsFollowUp(
                        OrderStatus.FOLLOW_UP,
                        Instant.parse("2026-11-20T11:50:00Z"),
                        Instant.parse("2026-11-20T12:00:00Z"),
                        2,
                        clock));
        // Already confirmed -> false
        assertFalse(
                OrderFollowUpPolicy.needsFollowUp(
                        OrderStatus.CONFIRMED,
                        Instant.parse("2026-11-19T00:00:00Z"),
                        Instant.parse("2026-11-19T00:00:00Z"),
                        2,
                        clock));
    }

    @Test
    @DisplayName(
            "CsvWriter escapes commas, quotes, newlines, guards formula injections, and formats Money")
    void csvWriterRfc4180AndFormulaGuard() {
        CsvWriter writer =
                new CsvWriter()
                        .row("Name", "Amount", "Note")
                        .row("A, \"B\"", Money.parse("1250.50"), "Line1\nLine2")
                        .row(List.of("=CMD()", "+1+1", "-2+3"))
                        .row(List.of("@SUM(1)", "\tTAB", "Normal"));

        String csv = writer.toCsvString();
        assertEquals(
                "Name,Amount,Note\r\n"
                        + "\"A, \"\"B\"\"\",1250.50,\"Line1\nLine2\"\r\n"
                        + "'=CMD(),'+1+1,'-2+3\r\n"
                        + "'@SUM(1),'\tTAB,Normal\r\n",
                csv);
        assertEquals(csv, new String(writer.toUtf8Bytes(), StandardCharsets.UTF_8));
    }
}
