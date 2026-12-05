package com.merqo.finance.domain;

import java.math.BigDecimal;

import com.merqo.common.money.Money;

/**
 * Computes current stock valuation components at cost with non-negative unit guards.
 *
 * <p>Responsibility: value on-hand plus in-inspection inventory at current cost, track the
 * in-inspection portion, track goods shipped with couriers at snapshot cost, and value pending
 * transfers in transit at current cost.
 *
 * <p>OOP concept: <b>Value Object (Record) &amp; Defensive Invariants</b> — clamps negative input
 * counts to zero so anomalous counters never produce negative asset values.
 *
 * @param onHandUnits non-negative on-hand quantity
 * @param inInspectionUnits non-negative quantity currently in inspection
 * @param stockValueAtCost {@code (onHandUnits + inInspectionUnits) * currentUnitCost}
 * @param inInspectionValue {@code inInspectionUnits * currentUnitCost}
 * @param unitsWithCouriers non-negative quantity shipped and not yet delivered/returned
 * @param withCouriersValue snapshot cost value of units with couriers
 * @param inTransitUnits non-negative quantity dispatched in transfers not yet received
 * @param inTransitValue {@code inTransitUnits * currentUnitCost}
 */
public record StockValuation(
        int onHandUnits,
        int inInspectionUnits,
        Money stockValueAtCost,
        Money inInspectionValue,
        int unitsWithCouriers,
        Money withCouriersValue,
        int inTransitUnits,
        Money inTransitValue) {

    public StockValuation {
        onHandUnits = Math.max(0, onHandUnits);
        inInspectionUnits = Math.max(0, inInspectionUnits);
        unitsWithCouriers = Math.max(0, unitsWithCouriers);
        inTransitUnits = Math.max(0, inTransitUnits);
        stockValueAtCost = stockValueAtCost == null ? Money.ZERO : stockValueAtCost;
        inInspectionValue = inInspectionValue == null ? Money.ZERO : inInspectionValue;
        withCouriersValue = withCouriersValue == null ? Money.ZERO : withCouriersValue;
        inTransitValue = inTransitValue == null ? Money.ZERO : inTransitValue;
    }

    /**
     * Computes stock valuation components for one variant at one location (or pre-valued courier
     * snapshot).
     *
     * @param onHand raw on-hand units (clamped to >= 0)
     * @param inInspection raw in-inspection units (clamped to >= 0)
     * @param currentCost current unit cost (nullable -> zero)
     * @param unitsWithCouriers units currently out with couriers (clamped to >= 0)
     * @param courierSnapshotValue total snapshot cost of goods with couriers
     * @param inTransitUnits dispatched minus received minus shortage units (clamped to >= 0)
     * @return immutable {@link StockValuation}
     */
    public static StockValuation of(
            int onHand,
            int inInspection,
            Money currentCost,
            int unitsWithCouriers,
            Money courierSnapshotValue,
            int inTransitUnits) {
        int safeOnHand = Math.max(0, onHand);
        int safeInspection = Math.max(0, inInspection);
        int safeCourierUnits = Math.max(0, unitsWithCouriers);
        int safeTransitUnits = Math.max(0, inTransitUnits);
        Money unitCost = currentCost == null ? Money.ZERO : currentCost;

        Money stockVal =
                unitCost.multipliedBy(BigDecimal.valueOf((long) safeOnHand + safeInspection));
        Money inspectionVal = unitCost.multipliedBy(BigDecimal.valueOf(safeInspection));
        Money transitVal = unitCost.multipliedBy(BigDecimal.valueOf(safeTransitUnits));
        Money safeCourierVal =
                safeCourierUnits == 0 || courierSnapshotValue == null
                        ? Money.ZERO
                        : courierSnapshotValue;

        return new StockValuation(
                safeOnHand,
                safeInspection,
                stockVal,
                inspectionVal,
                safeCourierUnits,
                safeCourierVal,
                safeTransitUnits,
                transitVal);
    }
}
