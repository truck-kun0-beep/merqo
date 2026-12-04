package com.merqo.orders.domain;

/**
 * Pure Java calculator for online sellable stock availability.
 *
 * <p>Responsibility: compute:
 *
 * <ul>
 *   <li>{@code DESK_ONLY}: {@code max(0, onHand - reserved - softHolds - onlineSafetyStock)}
 *   <li>{@code ALL_FLAGGED}: {@code max(0, sum_over_flagged(max(0, onHand - reserved -
 *       onlineSafetyStock)) - softHolds)}
 *   <li>Per-location staff view: {@code max(0, onHand - reserved)} (minus nothing for soft holds)
 * </ul>
 */
public final class OnlineAvailabilityCalculator {

    private OnlineAvailabilityCalculator() {}

    /** Per-location stock pool input for {@link #availableAllFlagged(Iterable, int)}. */
    public record LocationPool(int onHand, int reserved, int onlineSafetyStock) {}

    /**
     * Computes online sellable quantity for a SKU at the single fulfillment desk warehouse.
     *
     * @param onHand physical warehouse units
     * @param reserved hard-reserved units on confirmed orders
     * @param softHolds derived quantity in {@code PENDING_CONFIRMATION} and {@code FOLLOW_UP}
     *     orders
     * @param onlineSafetyStock safety buffer from {@code inventory_policies}
     * @return non-negative available online units
     */
    public static int available(int onHand, int reserved, int softHolds, int onlineSafetyStock) {
        int effectiveSoftHolds = Math.max(0, softHolds);
        int effectiveSafety = Math.max(0, onlineSafetyStock);
        long result = (long) onHand - reserved - effectiveSoftHolds - effectiveSafety;
        if (result <= 0) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, result);
    }

    /**
     * Computes online sellable quantity across all active locations flagged {@code sells_online},
     * applying each location's safety buffer before summing and subtracting unconfirmed soft holds
     * once.
     */
    public static int availableAllFlagged(Iterable<LocationPool> pools, int softHolds) {
        if (pools == null) {
            return 0;
        }
        long total = 0;
        for (LocationPool pool : pools) {
            if (pool == null) {
                continue;
            }
            int safety = Math.max(0, pool.onlineSafetyStock());
            long locSellable = (long) pool.onHand() - pool.reserved() - safety;
            if (locSellable > 0) {
                total += locSellable;
            }
        }
        long net = total - Math.max(0, softHolds);
        if (net <= 0) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, net);
    }

    /**
     * Computes physical available quantity at a single location for staff fulfilment diagnostics
     * (minus nothing for unconfirmed soft holds).
     */
    public static int availableAtLocation(int onHand, int reserved) {
        long result = (long) onHand - reserved;
        if (result <= 0) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, result);
    }
}
