package com.merqo.shipping.domain;

/**
 * The answer of a courier to a cancellation request.
 *
 * <p>Responsibility: tell whether the courier confirmed the cancellation and what it answered.
 *
 * <p>OOP concept: <b>Immutable value object</b>.
 *
 * @param courier the courier that owns the parcel
 * @param consignmentId the identifier of the parcel at the courier
 * @param cancelled whether the courier confirmed the cancellation
 * @param rawStatus the status the courier reported, may be {@code null}
 * @param message a short explanation, may be {@code null}
 */
public record CancelResult(
        Courier courier,
        String consignmentId,
        boolean cancelled,
        String rawStatus,
        String message) {}
