package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.merqo.common.money.Money;

/**
 * Ranks location performance rows across metrics with deterministic location-id tie-breaking.
 *
 * <p>Responsibility: compute sales per employee and cancellation rate per location, and sort branch
 * rows cleanly by any supported metric without non-deterministic ties.
 *
 * <p>OOP concept: <b>Comparator Strategy &amp; Pure Function</b> — parameterizes sort order via
 * {@link SortMetric} while keeping row state immutable.
 */
public final class BranchRanker {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private BranchRanker() {
        // Utility class: not meant to be instantiated.
    }

    /** Supported metrics by which locations may be ranked. */
    public enum SortMetric {
        NET_SALES,
        GROSS_PROFIT,
        OPERATING_PROFIT,
        MARGIN,
        SALES_PER_EMPLOYEE,
        CANCELLATION_RATE
    }

    /**
     * Input/output performance row for one location.
     *
     * @param locationId location id
     * @param locationCode location code
     * @param locationName location name
     * @param netSales net sales in period
     * @param grossProfit gross profit (nullable when cost-hidden)
     * @param operatingProfit operating profit (nullable when cost-hidden)
     * @param operatingMarginPercent operating margin % (nullable when hidden or 0 sales)
     * @param activeEmployees active assigned staff count (computed with minimum denominator 1)
     * @param salesPerEmployee {@code netSales / max(1, activeEmployees)}
     * @param orderCount total non-draft online/manual orders attributed to location
     * @param cancelledCount declined + cancelled orders
     * @param cancellationRatePercent {@code cancelledCount / orderCount * 100}, or {@code null}
     *     when {@code orderCount == 0}
     */
    public record BranchRow(
            UUID locationId,
            String locationCode,
            String locationName,
            Money netSales,
            Money grossProfit,
            Money operatingProfit,
            BigDecimal operatingMarginPercent,
            int activeEmployees,
            Money salesPerEmployee,
            long orderCount,
            long cancelledCount,
            BigDecimal cancellationRatePercent) {

        /**
         * Builds a {@link BranchRow} computing {@code salesPerEmployee} and {@code
         * cancellationRatePercent}.
         */
        public static BranchRow create(
                UUID locationId,
                String locationCode,
                String locationName,
                Money netSales,
                Money grossProfit,
                Money operatingProfit,
                BigDecimal operatingMarginPercent,
                int activeEmployees,
                long orderCount,
                long cancelledCount) {
            Money safeSales = netSales == null ? Money.ZERO : netSales;
            Money perEmployee = computeSalesPerEmployee(safeSales, activeEmployees);
            BigDecimal cancelRate = computeCancellationRate(cancelledCount, orderCount);
            return new BranchRow(
                    locationId,
                    locationCode,
                    locationName,
                    safeSales,
                    grossProfit,
                    operatingProfit,
                    operatingMarginPercent,
                    activeEmployees,
                    perEmployee,
                    orderCount,
                    cancelledCount,
                    cancelRate);
        }
    }

    /** Computes {@code netSales / max(1, activeEmployees)} rounded {@code HALF_UP}. */
    public static Money computeSalesPerEmployee(Money netSales, int activeEmployees) {
        Money safeSales = netSales == null ? Money.ZERO : netSales;
        int divisor = Math.max(1, activeEmployees);
        return Money.of(
                safeSales
                        .amount()
                        .divide(BigDecimal.valueOf(divisor), Money.SCALE, RoundingMode.HALF_UP));
    }

    /**
     * Computes {@code cancelled / totalOrders * 100}, returning {@code null} when totalOrders is 0.
     */
    public static BigDecimal computeCancellationRate(long cancelledOrders, long totalOrders) {
        if (totalOrders <= 0) {
            return null;
        }
        return BigDecimal.valueOf(cancelledOrders)
                .multiply(ONE_HUNDRED)
                .divide(BigDecimal.valueOf(totalOrders), Money.SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Sorts location rows by {@code metric} in ascending or descending order, placing {@code null}
     * metric values last and breaking ties by {@code locationId.toString()} ascending.
     *
     * @param rows location rows
     * @param metric chosen ranking metric (defaults to {@code NET_SALES})
     * @param descending {@code true} for highest-first, {@code false} for lowest-first
     * @return sorted immutable list
     */
    public static List<BranchRow> rank(
            List<BranchRow> rows, SortMetric metric, boolean descending) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        SortMetric resolved = metric == null ? SortMetric.NET_SALES : metric;
        Comparator<BranchRow> comparator =
                (a, b) -> {
                    BigDecimal va = extractMetric(a, resolved);
                    BigDecimal vb = extractMetric(b, resolved);
                    if (va == null && vb == null) {
                        return a.locationId().toString().compareTo(b.locationId().toString());
                    }
                    if (va == null) {
                        return 1;
                    }
                    if (vb == null) {
                        return -1;
                    }
                    int cmp = descending ? vb.compareTo(va) : va.compareTo(vb);
                    if (cmp != 0) {
                        return cmp;
                    }
                    return a.locationId().toString().compareTo(b.locationId().toString());
                };
        return rows.stream().sorted(comparator).toList();
    }

    private static BigDecimal extractMetric(BranchRow row, SortMetric metric) {
        return switch (metric) {
            case NET_SALES -> row.netSales() == null ? null : row.netSales().amount();
            case GROSS_PROFIT -> row.grossProfit() == null ? null : row.grossProfit().amount();
            case OPERATING_PROFIT ->
                    row.operatingProfit() == null ? null : row.operatingProfit().amount();
            case MARGIN -> row.operatingMarginPercent();
            case SALES_PER_EMPLOYEE ->
                    row.salesPerEmployee() == null ? null : row.salesPerEmployee().amount();
            case CANCELLATION_RATE -> row.cancellationRatePercent();
        };
    }
}
