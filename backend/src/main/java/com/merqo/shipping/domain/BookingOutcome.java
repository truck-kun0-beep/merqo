package com.merqo.shipping.domain;

/**
 * The state of one attempt to book a parcel with a courier.
 *
 * <p>Responsibility: name the four states a booking attempt may be in, so a retry after a failure
 * and a retry after an unknown outcome are told apart.
 *
 * <p>The states:
 *
 * <ul>
 *   <li>{@link #REQUESTED} — the attempt was written, the courier has not answered yet.
 *   <li>{@link #SUCCEEDED} — the courier has the parcel and the shipment exists.
 *   <li>{@link #FAILED} — the courier refused the request, so no parcel exists and a new attempt is
 *       allowed.
 *   <li>{@link #UNKNOWN} — the call did not end in a clear answer. The courier may or may not have
 *       the parcel, so a new attempt is refused until the parcel was looked up.
 * </ul>
 *
 * <p>OOP concept: <b>Enums with behaviour</b> — the retry rules travel on the constants.
 */
public enum BookingOutcome {
    /** The attempt was sent and no answer is known yet. */
    REQUESTED,
    /** The courier has the parcel. */
    SUCCEEDED,
    /** The courier refused the request and has no parcel. */
    FAILED,
    /** The courier may or may not have the parcel. */
    UNKNOWN;

    /**
     * Whether another attempt with a new idempotency key may be started.
     *
     * @return {@code true} when the order may be booked again right away
     */
    public boolean allowsNewAttempt() {
        return this == FAILED;
    }

    /**
     * Whether the parcel has to be looked up with the courier before anything else happens.
     *
     * @return {@code true} for {@link #UNKNOWN}
     */
    public boolean requiresLookup() {
        return this == UNKNOWN;
    }
}
