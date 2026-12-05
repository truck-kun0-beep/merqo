package com.merqo.finance.domain;

/**
 * Framework-free domain exception raised when a Phase 8 cost, allocation, capital, or reporting
 * rule fails.
 *
 * <p>Responsibility: carry a stable API error code and suggested HTTP status from pure Java domain
 * classes without coupling them to Spring or Servlet APIs.
 *
 * <p>OOP concept: <b>Separation of Concerns &amp; Encapsulation</b> — isolates finance domain
 * validation from HTTP framework transport.
 */
public class FinanceRuleException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String errorCode;
    private final int httpStatus;

    /**
     * Creates a finance domain rule exception.
     *
     * @param errorCode stable API error code
     * @param httpStatus HTTP status code for the API layer
     * @param message human-readable explanation
     */
    public FinanceRuleException(String errorCode, int httpStatus, String message) {
        super(message);
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    /**
     * Creates a 422 validation failure.
     *
     * @param errorCode stable API error code
     * @param message explanation
     * @return domain exception
     */
    public static FinanceRuleException validation(String errorCode, String message) {
        return new FinanceRuleException(errorCode, 422, message);
    }

    /**
     * Creates a 400 bad-request failure.
     *
     * @param errorCode stable API error code
     * @param message explanation
     * @return domain exception
     */
    public static FinanceRuleException badRequest(String errorCode, String message) {
        return new FinanceRuleException(errorCode, 400, message);
    }

    /**
     * Creates a 403 forbidden failure.
     *
     * @param message explanation
     * @return domain exception
     */
    public static FinanceRuleException forbidden(String message) {
        return new FinanceRuleException("FORBIDDEN", 403, message);
    }

    /**
     * Creates a 404 not-found failure (also used for out-of-scope records).
     *
     * @return domain exception
     */
    public static FinanceRuleException notFound() {
        return new FinanceRuleException("NOT_FOUND", 404, "The requested record was not found.");
    }

    /**
     * Returns the stable API error code.
     *
     * @return error code
     */
    public String getErrorCode() {
        return errorCode;
    }

    /**
     * Returns the HTTP status associated with this failure.
     *
     * @return HTTP status code
     */
    public int getHttpStatus() {
        return httpStatus;
    }
}
