package com.merqo.shipping.domain;

import com.merqo.orders.domain.OrderStatus;
import com.merqo.payments.domain.OrderPaymentPosition;

/**
 * The guard that decides whether an order may be marked ready to ship.
 *
 * <p>Responsibility: refuse the two things that make a parcel undeliverable — an order whose
 * payment is not settled, and an order whose phone number cannot be called.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>The payment of the order must be ready for shipment, which is the derived {@code
 *       readyForShipment} of the payment position.
 *   <li>The phone number of the order must be a valid Bangladeshi mobile number, because the rider
 *       calls it before the delivery.
 * </ul>
 *
 * <p>OOP concept: <b>Fail fast / Guard object</b> — the check happens before anything is written,
 * so a parcel is never booked for an order that may not leave the warehouse.
 */
public final class ReadyForShipmentGuard {

    private ReadyForShipmentGuard() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether the order may be marked ready to ship.
     *
     * @param orderStatus the current order status
     * @param position the derived payment position of the order
     * @param phoneNormalized the normalized phone number of the order, may be {@code null}
     * @return {@code true} when the order is allowed to become ready to ship
     */
    public static boolean isReady(
            OrderStatus orderStatus, OrderPaymentPosition position, String phoneNormalized) {
        if (orderStatus != OrderStatus.CONFIRMED) {
            return false;
        }
        if (position == null || !position.readyForShipment()) {
            return false;
        }
        return phoneNormalized != null && !phoneNormalized.isBlank();
    }

    /**
     * Refuses the request when the order may not be marked ready to ship.
     *
     * @param orderStatus the current order status
     * @param position the derived payment position of the order
     * @param phoneNormalized the normalized phone number of the order, may be {@code null}
     * @throws ShippingRuleException when the payment is not ready or the phone number is missing
     */
    public static void requireReady(
            OrderStatus orderStatus, OrderPaymentPosition position, String phoneNormalized) {
        if (position == null || !position.readyForShipment()) {
            throw new ShippingRuleException(
                    "PAYMENT_NOT_READY",
                    409,
                    "The payment of this order is not settled yet, so it may not be shipped.");
        }
        if (phoneNormalized == null || phoneNormalized.isBlank()) {
            throw new ShippingRuleException(
                    "INVALID_PHONE",
                    422,
                    "A valid normalized phone number is required before this order may be shipped.");
        }
    }
}
