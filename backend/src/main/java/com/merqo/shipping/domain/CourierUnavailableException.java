package com.merqo.shipping.domain;

/**
 * The courier could not be reached, so the outcome of the booking is not known.
 *
 * <p>Responsibility: name the failure of a timeout, a refused connection or a server error of the
 * courier, and say that the outcome may be unknown.
 *
 * <p>This is the one failure that must never be answered with "try again": a retry may send a
 * second parcel. Merqo answers with the unknown attempt flow instead, so the parcel is looked up
 * with the courier first.
 *
 * <p>OOP concept: <b>Inheritance</b> — a special case of {@link CourierException}.
 */
public class CourierUnavailableException extends CourierException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message a human readable explanation without any secret
     */
    public CourierUnavailableException(String message) {
        super("COURIER_UNAVAILABLE", 503, message);
    }

    /**
     * Whether the outcome of the request may be unknown, so a retry may be dangerous.
     *
     * @return always {@code true}
     */
    public boolean isOutcomeUnknown() {
        return true;
    }
}
