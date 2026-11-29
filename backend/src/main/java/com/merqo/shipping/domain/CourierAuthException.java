package com.merqo.shipping.domain;

/**
 * The credentials of the courier were refused, or its token could not be fetched.
 *
 * <p>Responsibility: name the failure of the authentication of a courier. The message never names
 * the key, the secret or the token.
 *
 * <p>OOP concept: <b>Inheritance</b> — a special case of {@link CourierException}.
 */
public class CourierAuthException extends CourierException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message a human readable explanation without any secret
     */
    public CourierAuthException(String message) {
        super("COURIER_AUTH_FAILED", 502, message);
    }
}
