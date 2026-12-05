package com.merqo.finance.domain.policy;

import java.math.BigDecimal;

/**
 * Pure policy detecting significant period-over-period gross margin drops on a product.
 *
 * <p>Responsibility: flag a product whose gross margin dropped strictly more than {@code
 * threshold.margin_drop_points} percentage points vs the equal-length preceding period, provided
 * both periods sold at least {@code threshold.margin_min_units} units.
 *
 * <p>OOP concept: <b>Policy Object</b> — guards against noisy low-volume margin swings using a
 * volume floor.
 */
public final class MarginDropPolicy {

    public static final BigDecimal DEFAULT_DROP_POINTS = new BigDecimal("5");
    public static final int DEFAULT_MIN_UNITS = 5;

    private MarginDropPolicy() {}

    /**
     * Evaluates whether gross margin dropped past the configured threshold with adequate volume.
     *
     * @param currentMarginPercent current period gross margin % (nullable -> false)
     * @param previousMarginPercent previous period gross margin % (nullable -> false)
     * @param currentUnits units sold in current period
     * @param previousUnits units sold in previous period
     * @param thresholdDropPoints percentage-point drop threshold (nullable -> default 5)
     * @param minUnits minimum unit volume in both periods (nullable/<=0 -> default 5)
     * @return {@code true} when both periods meet {@code minUnits} and {@code (previousMargin -
     *     currentMargin) > thresholdDropPoints}
     */
    public static boolean isMarginDropping(
            BigDecimal currentMarginPercent,
            BigDecimal previousMarginPercent,
            long currentUnits,
            long previousUnits,
            BigDecimal thresholdDropPoints,
            int minUnits) {
        if (currentMarginPercent == null || previousMarginPercent == null) {
            return false;
        }
        int requiredUnits = minUnits <= 0 ? DEFAULT_MIN_UNITS : minUnits;
        if (currentUnits < requiredUnits || previousUnits < requiredUnits) {
            return false;
        }
        BigDecimal threshold =
                thresholdDropPoints == null ? DEFAULT_DROP_POINTS : thresholdDropPoints;
        BigDecimal drop = previousMarginPercent.subtract(currentMarginPercent);
        return drop.compareTo(threshold) > 0;
    }
}
