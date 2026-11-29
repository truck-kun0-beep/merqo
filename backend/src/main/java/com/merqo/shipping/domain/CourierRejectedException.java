package com.merqo.shipping.domain;

/**
 * The courier refused the request because something in it was wrong.
 *
 * <p>Responsibility: name a validation failure of the courier and carry a message that was cleaned
 * up first, so no body of the courier and no secret ever reaches the browser.
 *
 * <p>A rejected request is never retried with the same payload, because the courier refused it.
 *
 * <p>OOP concept: <b>Inheritance</b> — a special case of {@link CourierException}.
 */
public class CourierRejectedException extends CourierException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message a human readable explanation without any secret
     */
    public CourierRejectedException(String message) {
        super("COURIER_REJECTED", 422, message);
    }

    /**
     * Whether the request may be tried again.
     *
     * @return always {@code false}
     */
    public boolean isRetryable() {
        return false;
    }
}
