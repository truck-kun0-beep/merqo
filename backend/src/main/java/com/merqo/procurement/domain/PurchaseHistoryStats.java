package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.merqo.common.money.Money;

/**
 * Pure Java purchase price and quantity statistics calculator.
 *
 * <p>Responsibility: compute last purchase, min unit cost, max unit cost, quantity-weighted average
 * cost ({@code sum(qty * unitCost) / sum(qty)}, rounded with {@link Money}), total quantity, and
 * purchase count from a list of purchase observations, handling empty lists cleanly.
 *
 * <p>OOP concept: <b>Value Object &amp; Pure Function</b> — immutable derived statistics without
 * storing aggregates in the database.
 */
public final class PurchaseHistoryStats {

    private PurchaseHistoryStats() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * One purchase observation from a goods receipt line.
     *
     * @param purchasedAt UTC timestamp of the receipt
     * @param supplierId supplier id
     * @param supplierName supplier name (nullable)
     * @param quantity whole quantity received (&gt; 0)
     * @param unitCost unit cost (&gt;= 0)
     */
    public record PurchasePoint(
            Instant purchasedAt,
            UUID supplierId,
            String supplierName,
            int quantity,
            BigDecimal unitCost) {}

    /**
     * Derived summary across a set of purchase points.
     *
     * @param lastPurchase most recent purchase point, or {@code null} when empty
     * @param minUnitCost lowest unit cost observed, or {@code null} when empty
     * @param maxUnitCost highest unit cost observed, or {@code null} when empty
     * @param weightedAverageCost {@code sum(qty * unitCost) / sum(qty)} rounded via {@link Money},
     *     or {@code null} when empty
     * @param totalQuantity sum of quantities across all purchases
     * @param purchaseCount number of purchase records
     */
    public record Stats(
            PurchasePoint lastPurchase,
            Money minUnitCost,
            Money maxUnitCost,
            Money weightedAverageCost,
            long totalQuantity,
            int purchaseCount) {

        /** Convenience accessor for the latest unit cost, or {@code null} when empty. */
        public Money lastUnitCost() {
            return lastPurchase == null ? null : Money.of(lastPurchase.unitCost());
        }
    }

    /**
     * Computes derived statistics from purchase points.
     *
     * @param points purchase observations
     * @return immutable {@link Stats}
     */
    public static Stats compute(List<PurchasePoint> points) {
        Objects.requireNonNull(points, "Purchase points must not be null.");
        if (points.isEmpty()) {
            return new Stats(null, null, null, null, 0L, 0);
        }

        PurchasePoint latest = null;
        Money min = null;
        Money max = null;
        long totalQty = 0L;
        BigDecimal weightedNumerator = BigDecimal.ZERO;

        for (PurchasePoint point : points) {
            Objects.requireNonNull(point, "Purchase point must not be null.");
            if (point.quantity() <= 0) {
                throw new IllegalArgumentException("Purchase quantity must be positive.");
            }
            Money cost = Money.of(point.unitCost());
            if (cost.isNegative()) {
                throw new IllegalArgumentException("Unit cost must not be negative.");
            }
            if (latest == null || compareChronological(point, latest) > 0) {
                latest = point;
            }
            min = (min == null) ? cost : min.min(cost);
            max = (max == null) ? cost : max.max(cost);

            BigDecimal qty = BigDecimal.valueOf(point.quantity());
            totalQty += point.quantity();
            weightedNumerator = weightedNumerator.add(cost.amount().multiply(qty));
        }

        Money weightedAvg =
                Money.of(
                        weightedNumerator.divide(
                                BigDecimal.valueOf(totalQty), 10, RoundingMode.HALF_UP));

        return new Stats(latest, min, max, weightedAvg, totalQty, points.size());
    }

    private static int compareChronological(PurchasePoint a, PurchasePoint b) {
        return Comparator.comparing(
                        PurchasePoint::purchasedAt,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .compare(a, b);
    }
}
