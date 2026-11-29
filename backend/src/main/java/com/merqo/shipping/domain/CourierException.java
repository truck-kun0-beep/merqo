package com.merqo.shipping.domain;

/**
 * The base of every failure a courier may cause.
 *
 * <p>Responsibility: carry a stable error code and a suggested HTTP status, and hold the message
 * that is safe to show. The message never contains a request header, a token or any other secret.
 *
 * <p>OOP concept: <b>Inheritance</b> — the API layer catches this one type, and the subclasses
 * describe what kind of failure happened.
 */
public abstract class CourierException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String errorCode;
    private final int httpStatus;

    /**
     * Creates a courier failure.
     *
     * @param errorCode stable API error code
     * @param httpStatus HTTP status code for the API layer
     * @param message a human readable explanation without any secret
     */
    protected CourierException(String errorCode, int httpStatus, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    /**
     * The stable code clients can rely on.
     *
     * @return the error code
     */
    public String getErrorCode() {
        return errorCode;
    }

    /**
     * The HTTP status this error maps to.
     *
     * @return the HTTP status
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
