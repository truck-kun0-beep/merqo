package com.merqo.procurement.domain;

import com.merqo.inventory.domain.LowStockPolicy;

/**
 * Deterministic restock suggestion calculator for one location and variant.
 *
 * <p>Responsibility: decide whether a variant needs restocking at a location and compute the
 * suggested order quantity without AI or heuristics.
 *
 * <p>Formula:
 *
 * <ul>
 *   <li>Effective reorder point = {@code policyReorderPoint} when present, otherwise {@code
 *       defaultReorderPoint} (Phase 2 setting {@code inventory.default_reorder_point}, default 5).
 *   <li>Needs restock when {@code effectiveReorderPoint > 0} and {@code available + onOrder <=
 *       effectiveReorderPoint}.
 *   <li>Effective target = {@code policyTargetStock} when {@code policyTargetStock >
 *       effectiveReorderPoint}, otherwise {@code effectiveReorderPoint * 2}.
 *   <li>Suggested quantity = {@code max(1, effectiveTarget - (available + onOrder))}.
 * </ul>
 *
 * <p>OOP concept: <b>Pure Function &amp; Value Object</b> — returns an immutable suggestion record
 * computed purely from stock position, policy thresholds, and open on-order quantities.
 */
public final class RestockSuggester {

    private RestockSuggester() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Deterministic restock evaluation result.
     *
     * @param needsRestock {@code true} when restocking is recommended
     * @param effectiveReorderPoint reorder point applied
     * @param effectiveTarget target stock level applied
     * @param suggestedQuantity suggested quantity to order (0 when {@code !needsRestock}, &gt;= 1
     *     otherwise)
     */
    public record Suggestion(
            boolean needsRestock,
            int effectiveReorderPoint,
            int effectiveTarget,
            int suggestedQuantity) {}

    /**
     * Evaluates restock need using the default Phase 2 reorder point ({@value
     * LowStockPolicy#DEFAULT_REORDER_POINT}).
     *
     * @param available available stock ({@code onHand - reserved})
     * @param onOrder open purchase order outstanding quantity destined for this location
     * @param policyReorderPoint optional variant-location policy reorder point
     * @param policyTargetStock optional variant-location policy target stock
     * @return immutable {@link Suggestion}
     */
    public static Suggestion evaluate(
            int available, int onOrder, Integer policyReorderPoint, Integer policyTargetStock) {
        return evaluate(
                available,
                onOrder,
                policyReorderPoint,
                policyTargetStock,
                LowStockPolicy.DEFAULT_REORDER_POINT);
    }

    /**
     * Evaluates restock need with an explicit business default reorder point setting.
     *
     * @param available available stock ({@code onHand - reserved})
     * @param onOrder open purchase order outstanding quantity destined for this location
     * @param policyReorderPoint optional variant-location policy reorder point
     * @param policyTargetStock optional variant-location policy target stock
     * @param defaultReorderPoint value of {@code inventory.default_reorder_point}
     * @return immutable {@link Suggestion}
     */
    public static Suggestion evaluate(
            int available,
            int onOrder,
            Integer policyReorderPoint,
            Integer policyTargetStock,
            int defaultReorderPoint) {
        int reorderPoint = policyReorderPoint != null ? policyReorderPoint : defaultReorderPoint;
        int target =
                (policyTargetStock != null && policyTargetStock > reorderPoint)
                        ? policyTargetStock
                        : reorderPoint * 2;

        if (reorderPoint <= 0) {
            return new Suggestion(false, Math.max(0, reorderPoint), Math.max(0, target), 0);
        }

        int effectivePosition = available + Math.max(0, onOrder);
        if (effectivePosition > reorderPoint) {
            return new Suggestion(false, reorderPoint, target, 0);
        }

        int suggestedQty = Math.max(1, target - effectivePosition);
        return new Suggestion(true, reorderPoint, target, suggestedQty);
    }
}
