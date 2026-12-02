package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pure Java calculator for percentage price change between consecutive purchases from a supplier.
 *
 * <p>Responsibility: compute {@code ((current - previous) / previous) * 100} rounded to 2 decimal
 * places, returning {@code null} when there is no previous cost or the previous cost is zero (never
 * dividing by zero).
 *
 * <p>OOP concept: <b>Pure Function</b> — stateless, null-safe, division-by-zero-safe calculation.
 */
public final class PriceChange {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private PriceChange() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Computes percentage change from {@code previousCost} to {@code currentCost}.
     *
     * @param currentCost current unit cost (nullable)
     * @param previousCost prior unit cost from the same supplier for the same variant (nullable)
     * @return percentage change rounded to 2 decimals, or {@code null} when unavailable or prior is
     *     zero
     */
    public static BigDecimal percentChange(BigDecimal currentCost, BigDecimal previousCost) {
        if (currentCost == null || previousCost == null || previousCost.signum() == 0) {
            return null;
        }
        return currentCost
                .subtract(previousCost)
                .multiply(ONE_HUNDRED)
                .divide(previousCost, 2, RoundingMode.HALF_UP);
    }
}
