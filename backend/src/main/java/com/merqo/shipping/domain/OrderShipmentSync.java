package com.merqo.shipping.domain;

import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.OrderTransitions;

/**
 * Decides which order status follows a shipment status.
 *
 * <p>Responsibility: translate the status of a parcel into the order status that Merqo records
 * next. The order never follows the parcel blindly: the shipment status only names the target, and
 * the {@link OrderTransitions} table decides whether the move is allowed.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>The first {@code PICKED_UP}, {@code IN_TRANSIT} or {@code OUT_FOR_DELIVERY} moves a {@code
 *       READY_TO_SHIP} order to {@code SHIPPED}. This is the moment the stock leaves the warehouse.
 *   <li>{@code DELIVERED} moves a {@code SHIPPED} order to {@code DELIVERED}.
 *   <li>{@code DELIVERY_FAILED} and {@code RETURNING} move a {@code SHIPPED} order to {@code
 *       REFUSED}.
 *   <li>{@code PARTIAL_DELIVERED} changes no order status and raises a review flag, because staff
 *       still have to say what was collected and what came back.
 *   <li>{@code CANCELLED} changes no order status: the parcel never left and the order stays ready
 *       to ship.
 * </ul>
 *
 * <p>OOP concept: <b>Policy object</b> — the mapping lives in one place, so the poller, the manual
 * refresh, the manual override and the simulator all move the order the same way.
 */
public final class OrderShipmentSync {

    /**
     * The result of the mapping.
     *
     * @param targetOrderStatus the order status to move to, {@code null} when the order does not
     *     move
     * @param needsReview whether staff have to look at this shipment before it is finished
     */
    public record SyncDecision(OrderStatus targetOrderStatus, boolean needsReview) {

        /**
         * Whether the order status changes.
         *
         * @return {@code true} when there is a target status
         */
        public boolean changesOrderStatus() {
            return targetOrderStatus != null;
        }
    }

    private OrderShipmentSync() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Decides which order status follows a shipment status.
     *
     * @param currentOrderStatus the order status right now
     * @param shipmentStatus the status of the parcel
     * @return the decision, never {@code null}
     */
    public static SyncDecision decide(
            OrderStatus currentOrderStatus, ShipmentStatus shipmentStatus) {
        if (currentOrderStatus == null || shipmentStatus == null) {
            return new SyncDecision(null, false);
        }
        OrderStatus target = targetFor(shipmentStatus);
        boolean needsReview = shipmentStatus == ShipmentStatus.PARTIAL_DELIVERED;
        if (target == null) {
            return new SyncDecision(null, needsReview);
        }
        if (currentOrderStatus == target) {
            return new SyncDecision(null, needsReview);
        }
        if (!OrderTransitions.canTransition(currentOrderStatus, target)) {
            return new SyncDecision(null, needsReview);
        }
        return new SyncDecision(target, needsReview);
    }

    private static OrderStatus targetFor(ShipmentStatus shipmentStatus) {
        return switch (shipmentStatus) {
            case PICKED_UP, IN_TRANSIT, OUT_FOR_DELIVERY -> OrderStatus.SHIPPED;
            case DELIVERED -> OrderStatus.DELIVERED;
            case DELIVERY_FAILED, RETURNING -> OrderStatus.REFUSED;
            default -> null;
        };
    }
}
