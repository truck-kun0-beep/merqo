package com.merqo.shipping.domain;

/**
 * The courier has no credentials, so a parcel may not be booked with it.
 *
 * <p>Responsibility: name the failure of a courier that was never configured. The application still
 * starts: the registry hands out the provider, and the provider says that it is not ready.
 *
 * <p>OOP concept: <b>Inheritance</b> — a special case of {@link CourierException}.
 */
public class CourierNotConfiguredException extends CourierException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the failure.
     *
     * @param message a human readable explanation without any secret
     */
    public CourierNotConfiguredException(String message) {
        super("COURIER_NOT_CONFIGURED", 409, message);
    }
}
