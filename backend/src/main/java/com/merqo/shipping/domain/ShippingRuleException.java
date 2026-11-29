package com.merqo.shipping.domain;

/**
 * Framework-free domain exception raised when a shipping rule fails.
 *
 * <p>Responsibility: carry a stable API error code and a suggested HTTP status from the pure Java
 * shipping rules, without coupling them to Spring or to the servlet API.
 *
 * <p>OOP concept: <b>Separation of Concerns &amp; Encapsulation</b> — the shipping rules report
 * typed failures using immutable error metadata that is translated once at the web boundary.
 */
public class ShippingRuleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String errorCode;
    private final int httpStatus;

    /**
     * Creates a shipping domain rule exception.
     *
     * @param errorCode stable API error code
     * @param httpStatus HTTP status code for the API layer
     * @param message human-readable explanation
     */
    public ShippingRuleException(String errorCode, int httpStatus, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    /**
     * Returns the stable API error code.
     *
     * @return the error code
     */
    public String getErrorCode() {
        return errorCode;
    }

    /**
     * Returns the HTTP status associated with this failure.
     *
     * @return the HTTP status
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
