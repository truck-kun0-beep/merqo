package com.merqo.shipping.domain;

import java.math.BigDecimal;

/**
 * The answer of a courier to a booking request.
 *
 * <p>Responsibility: carry the identifiers of the new parcel and the status the courier reported
 * right away.
 *
 * <p>OOP concept: <b>Immutable value object</b>.
 *
 * @param courier the courier that booked the parcel
 * @param consignmentId the identifier of the parcel at the courier
 * @param trackingCode the tracking code of the parcel, may be {@code null}
 * @param merchantRef the reference the courier received
 * @param rawStatus the status the courier reported right away, may be {@code null}
 * @param status the internal status of that raw status
 * @param codAmount the cash the courier will collect
 */
public record BookingResult(
        Courier courier,
        String consignmentId,
        String trackingCode,
        String merchantRef,
        String rawStatus,
        ShipmentStatus status,
        BigDecimal codAmount) {}
