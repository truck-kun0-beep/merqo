package com.merqo.shipping.domain;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The answer of a courier to a tracking question.
 *
 * <p>Responsibility: carry the status of a parcel and the numbers the courier reported with it.
 *
 * <p>OOP concept: <b>Immutable value object</b>.
 *
 * @param courier the courier that owns the parcel
 * @param consignmentId the identifier of the parcel at the courier
 * @param rawStatus the status exactly as the courier wrote it, may be {@code null}
 * @param status the internal status of that raw status
 * @param occurredAt when the courier says the status happened, may be {@code null}
 * @param collectedAmount the cash the courier says it collected, may be {@code null}
 * @param deliveryCharge the delivery charge the courier reported, may be {@code null}
 */
public record TrackingResult(
        Courier courier,
        String consignmentId,
        String rawStatus,
        ShipmentStatus status,
        Instant occurredAt,
        BigDecimal collectedAmount,
        BigDecimal deliveryCharge) {}
