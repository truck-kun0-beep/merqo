package com.merqo.finance.domain.policy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import com.merqo.common.time.BusinessTime;

/**
 * Pure policy deciding whether stocked inventory qualifies as dead (slow-moving) stock.
 *
 * <p>Responsibility: flag a SKU at a location as dead stock when stock &gt; 0, there has been no
 * POS or delivered online sale for at least {@code thresholdDays}, and the variant first received
 * stock strictly longer ago than {@code thresholdDays} (so newly stocked products are not falsely
 * flagged).
 *
 * <p>OOP concept: <b>Policy Object</b> — encapsulates the boundary between healthy new inventory
 * and ageing slow stock.
 */
public final class DeadStockPolicy {

    public static final int DEFAULT_DEAD_STOCK_DAYS = 60;

    private DeadStockPolicy() {}

    /**
     * Evaluates dead-stock eligibility using {@code Asia/Dhaka} business days.
     *
     * @param stockUnits current on-hand + in-inspection quantity (&gt; 0 to trigger)
     * @param firstStockReceivedDate Dhaka date the variant first received stock at the location
     * @param lastSoldDate Dhaka date of last POS or delivered sale at the location (nullable if
     *     never sold)
     * @param thresholdDays {@code threshold.dead_stock_days} (&lt;= 0 disables)
     * @param clock injected clock
     * @return {@code true} when stock &gt; 0, age since first receipt &gt; thresholdDays, and no
     *     sale within the last {@code thresholdDays} Dhaka days
     */
    public static boolean isDeadStock(
            int stockUnits,
            LocalDate firstStockReceivedDate,
            LocalDate lastSoldDate,
            int thresholdDays,
            Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null.");
        }
        if (stockUnits <= 0 || firstStockReceivedDate == null || thresholdDays <= 0) {
            return false;
        }
        LocalDate today = BusinessTime.today(clock);
        long ageSinceReceipt = ChronoUnit.DAYS.between(firstStockReceivedDate, today);
        if (ageSinceReceipt <= thresholdDays) {
            return false;
        }
        if (lastSoldDate == null) {
            return true;
        }
        long daysSinceLastSale = ChronoUnit.DAYS.between(lastSoldDate, today);
        return daysSinceLastSale >= thresholdDays;
    }
}
