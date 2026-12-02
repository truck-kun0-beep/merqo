package com.merqo.procurement.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.merqo.common.error.ErrorCodes;

/**
 * The single state transition table for purchase orders.
 *
 * <p>Responsibility: decide whether a purchase order may move from one {@link PurchaseOrderStatus}
 * to another and throw {@link ProcurementRuleException} with {@code INVALID_TRANSITION} on illegal
 * transitions.
 *
 * <p>Transition table:
 *
 * <pre>
 *   DRAFT              -&gt; APPROVED, CANCELLED
 *   APPROVED           -&gt; SENT, PARTIALLY_RECEIVED, RECEIVED, CANCELLED
 *   SENT               -&gt; PARTIALLY_RECEIVED, RECEIVED, CANCELLED
 *   PARTIALLY_RECEIVED -&gt; PARTIALLY_RECEIVED, RECEIVED, CLOSED_SHORT
 *   RECEIVED           -&gt; (terminal)
 *   CLOSED_SHORT       -&gt; (terminal)
 *   CANCELLED          -&gt; (terminal)
 * </pre>
 *
 * <p>OOP concept: <b>State Pattern as Transition Table &amp; Fail Fast</b> — centralizes all legal
 * transitions in one immutable map.
 */
public final class PurchaseOrderTransitions {

    private static final Map<PurchaseOrderStatus, Set<PurchaseOrderStatus>> TABLE =
            new EnumMap<>(PurchaseOrderStatus.class);

    static {
        TABLE.put(
                PurchaseOrderStatus.DRAFT,
                EnumSet.of(PurchaseOrderStatus.APPROVED, PurchaseOrderStatus.CANCELLED));
        TABLE.put(
                PurchaseOrderStatus.APPROVED,
                EnumSet.of(
                        PurchaseOrderStatus.SENT,
                        PurchaseOrderStatus.PARTIALLY_RECEIVED,
                        PurchaseOrderStatus.RECEIVED,
                        PurchaseOrderStatus.CANCELLED));
        TABLE.put(
                PurchaseOrderStatus.SENT,
                EnumSet.of(
                        PurchaseOrderStatus.PARTIALLY_RECEIVED,
                        PurchaseOrderStatus.RECEIVED,
                        PurchaseOrderStatus.CANCELLED));
        TABLE.put(
                PurchaseOrderStatus.PARTIALLY_RECEIVED,
                EnumSet.of(
                        PurchaseOrderStatus.PARTIALLY_RECEIVED,
                        PurchaseOrderStatus.RECEIVED,
                        PurchaseOrderStatus.CLOSED_SHORT));
        TABLE.put(PurchaseOrderStatus.RECEIVED, EnumSet.noneOf(PurchaseOrderStatus.class));
        TABLE.put(PurchaseOrderStatus.CLOSED_SHORT, EnumSet.noneOf(PurchaseOrderStatus.class));
        TABLE.put(PurchaseOrderStatus.CANCELLED, EnumSet.noneOf(PurchaseOrderStatus.class));
    }

    private PurchaseOrderTransitions() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether transitioning from {@code from} to {@code to} is allowed.
     *
     * @param from current status
     * @param to target status
     * @return {@code true} when permitted
     */
    public static boolean isAllowed(PurchaseOrderStatus from, PurchaseOrderStatus to) {
        if (from == null || to == null) {
            return false;
        }
        Set<PurchaseOrderStatus> allowed = TABLE.get(from);
        return allowed != null && allowed.contains(to);
    }

    /**
     * Returns the immutable set of statuses reachable directly from {@code from}.
     *
     * @param from current status
     * @return allowed target statuses
     */
    public static Set<PurchaseOrderStatus> allowedFrom(PurchaseOrderStatus from) {
        if (from == null) {
            return Set.of();
        }
        Set<PurchaseOrderStatus> allowed = TABLE.get(from);
        return allowed == null ? Set.of() : Set.copyOf(allowed);
    }

    /**
     * Asserts that transitioning from {@code from} to {@code to} is allowed.
     *
     * @param from current status
     * @param to target status
     * @throws ProcurementRuleException with {@code INVALID_TRANSITION} (HTTP 409) when illegal
     */
    public static void require(PurchaseOrderStatus from, PurchaseOrderStatus to) {
        if (!isAllowed(from, to)) {
            throw new ProcurementRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "A purchase order cannot move from " + from + " to " + to + ".");
        }
    }
}
