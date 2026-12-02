package com.merqo.procurement.domain;

import java.math.BigDecimal;

/**
 * Pure Java policy flagging unusual supplier price increases.
 *
 * <p>Responsibility: flag a purchase price rise strictly greater than {@code
 * threshold.supplier_price_rise_percent} (default {@code 10}).
 *
 * <p>OOP concept: <b>Policy Object</b> — centralizes the price-rise threshold rule.
 */
public final class SupplierPriceRisePolicy {

    /** Default percentage rise threshold when the setting is omitted. */
    public static final BigDecimal DEFAULT_THRESHOLD_PERCENT = new BigDecimal("10");

    private SupplierPriceRisePolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether {@code changePercent} represents a price rise strictly above {@code
     * thresholdPercent}.
     *
     * @param changePercent percentage change (nullable)
     * @param thresholdPercent configured threshold (nullable; defaults to {@code 10})
     * @return {@code true} when {@code changePercent > threshold}
     */
    public static boolean isPriceRise(BigDecimal changePercent, BigDecimal thresholdPercent) {
        if (changePercent == null) {
            return false;
        }
        BigDecimal threshold =
                thresholdPercent == null ? DEFAULT_THRESHOLD_PERCENT : thresholdPercent;
        return changePercent.compareTo(threshold) > 0;
    }

    /**
     * Convenience overload evaluating directly from {@code currentCost} and {@code previousCost}.
     *
     * @param currentCost current unit cost
     * @param previousCost prior unit cost
     * @param thresholdPercent configured threshold (nullable; defaults to {@code 10})
     * @return {@code true} when percentage rise exceeds threshold
     */
    public static boolean isPriceRise(
            BigDecimal currentCost, BigDecimal previousCost, BigDecimal thresholdPercent) {
        return isPriceRise(PriceChange.percentChange(currentCost, previousCost), thresholdPercent);
    }
}
