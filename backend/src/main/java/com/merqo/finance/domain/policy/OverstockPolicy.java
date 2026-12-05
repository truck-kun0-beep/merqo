package com.merqo.finance.domain.policy;

/**
 * Pure policy identifying overstocked inventory with excessive days of cover.
 *
 * <p>Responsibility: flag variants whose available stock significantly exceeds recent demand and
 * reorder levels so managers can rebalance stock across locations.
 *
 * <p>OOP concept: <b>Policy Object</b> — expresses consistent overstock thresholds independent of
 * report queries.
 */
public final class OverstockPolicy {

    /** Multiplier over 30-day sales (~90 days cover) triggering overstock when moving. */
    public static final int SALES_COVER_MULTIPLIER = 3;

    /** Minimum absolute units needed when a SKU has zero recent sales and small reorder point. */
    public static final int ZERO_SALES_MIN_UNITS = 20;

    private OverstockPolicy() {}

    /**
     * Evaluates whether a variant at a location is overstocked.
     *
     * @param availableUnits current available units
     * @param reorderPoint variant/default reorder point (&gt;= 0)
     * @param unitsSoldLast30Days POS + delivered sales units in the last 30 days (&gt;= 0)
     * @return {@code true} when stocked above excess cover thresholds
     */
    public static boolean isOverstocked(
            int availableUnits, int reorderPoint, long unitsSoldLast30Days) {
        if (availableUnits <= 0) {
            return false;
        }
        int safeReorder = Math.max(0, reorderPoint);
        if (unitsSoldLast30Days <= 0) {
            int floor = Math.max(safeReorder * 3, ZERO_SALES_MIN_UNITS);
            return availableUnits > floor;
        }
        return availableUnits > unitsSoldLast30Days * SALES_COVER_MULTIPLIER
                && availableUnits > safeReorder * 2L;
    }
}
