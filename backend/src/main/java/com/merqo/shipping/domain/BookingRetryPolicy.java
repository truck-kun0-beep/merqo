package com.merqo.shipping.domain;

/**
 * Decides what may be done with a booking attempt.
 *
 * <p>Responsibility: keep Merqo from booking the same parcel twice when the answer of the courier
 * was not clear.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>After {@link BookingOutcome#FAILED} a new attempt is allowed. The courier refused, so it
 *       has no parcel.
 *   <li>After {@link BookingOutcome#UNKNOWN} a new attempt is refused. The courier may have the
 *       parcel, and a second parcel for one order would send the customer two parcels.
 *   <li>After {@link BookingOutcome#UNKNOWN} the parcel has to be looked up with the courier first.
 *       If the courier has it, the attempt becomes {@link BookingOutcome#SUCCEEDED}. If the courier
 *       definitely has none, the attempt becomes {@link BookingOutcome#FAILED} and a new attempt is
 *       allowed.
 *   <li>The same idempotency key always gives the same result, so a repeated click never books a
 *       second parcel.
 * </ul>
 *
 * <p>OOP concept: <b>Policy object</b> — the retry rules live in one place, so the booking service
 * and the check-booking endpoint cannot disagree about them.
 */
public final class BookingRetryPolicy {

    /** What the service may do with an attempt. */
    public enum Decision {
        /** The order may be booked with a new idempotency key. */
        RETRY_ALLOWED,
        /** The order may not be booked again. The caller looks the parcel up with the courier. */
        RETRY_REFUSED,
        /** The same idempotency key was used before, so the old result is returned. */
        RETURN_EXISTING_RESULT
    }

    private BookingRetryPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Decides what may be done with an attempt that is already known.
     *
     * @param outcome the state of the attempt
     * @param sameIdempotencyKey whether the caller used the same idempotency key as before
     * @return the decision
     */
    public static Decision decide(BookingOutcome outcome, boolean sameIdempotencyKey) {
        if (outcome == null) {
            return Decision.RETRY_ALLOWED;
        }
        if (sameIdempotencyKey) {
            return Decision.RETURN_EXISTING_RESULT;
        }
        return outcome.allowsNewAttempt() ? Decision.RETRY_ALLOWED : Decision.RETRY_REFUSED;
    }

    /**
     * Decides what may be done after the parcel was looked up with the courier.
     *
     * @param outcome the state of the attempt before the lookup
     * @param courierHasParcel whether the courier confirmed the parcel
     * @return the decision
     */
    public static Decision decideAfterLookup(BookingOutcome outcome, boolean courierHasParcel) {
        if (outcome == null || outcome != BookingOutcome.UNKNOWN) {
            return decide(outcome, false);
        }
        return courierHasParcel ? Decision.RETURN_EXISTING_RESULT : Decision.RETRY_ALLOWED;
    }

    /**
     * The state an attempt moves to after a lookup with the courier.
     *
     * @param outcome the state of the attempt before the lookup
     * @param courierHasParcel whether the courier confirmed the parcel
     * @return the new state
     */
    public static BookingOutcome stateAfterLookup(
            BookingOutcome outcome, boolean courierHasParcel) {
        if (outcome == null) {
            return BookingOutcome.FAILED;
        }
        if (outcome != BookingOutcome.UNKNOWN) {
            return outcome;
        }
        return courierHasParcel ? BookingOutcome.SUCCEEDED : BookingOutcome.FAILED;
    }
}
