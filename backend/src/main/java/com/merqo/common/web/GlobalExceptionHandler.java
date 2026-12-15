package com.merqo.common.web;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;

import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.merqo.common.error.BusinessException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ProblemDetail;
import com.merqo.common.error.PromotionConflictException;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.orders.domain.OrderRuleException;
import com.merqo.payments.domain.PaymentRuleException;
import com.merqo.pos.domain.PosRuleException;
import com.merqo.procurement.domain.ProcurementRuleException;
import com.merqo.shipping.domain.CourierException;
import com.merqo.shipping.domain.ShippingRuleException;

/**
 * Turns every failure into the one error format the frontend understands.
 *
 * <p>Responsibility: catch exceptions from controllers and services and answer with an RFC 7807
 * problem detail that carries a stable {@code errorCode}.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Polymorphism</b> - each {@code @ExceptionHandler} method handles a different type of
 *       failure, and Spring picks the most specific match.
 *   <li><b>Single responsibility</b> - this class only translates errors into responses; it never
 *       decides what is a valid business outcome.
 *   <li><b>Abstraction</b> - callers only need to know the problem detail shape, not which
 *       exception produced it.
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** The URI prefix used for the problem {@code type} field. */
    public static final String PROBLEM_TYPE_BASE = "https://merqo.dev/problems/";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Clock clock;

    /**
     * Creates the handler.
     *
     * @param clock the clock used for the failure timestamp
     */
    public GlobalExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    /**
     * Handles the expected business failures.
     *
     * @param exception the raised business exception
     * @param request the current request
     * @return the problem detail response
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ProblemDetail> handleBusinessException(
            BusinessException exception, HttpServletRequest request) {
        log.info(
                "Business rule rejected the request: code={} message={}",
                exception.getErrorCode(),
                exception.getMessage());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + exception.getErrorCode().toLowerCase(),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java POS domain rule rejections.
     *
     * @param exception the raised POS domain rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(PosRuleException.class)
    public ResponseEntity<ProblemDetail> handlePosRuleException(
            PosRuleException exception, HttpServletRequest request) {
        log.info(
                "POS rule rejected the request: code={} message={}",
                exception.getErrorCode(),
                exception.getMessage());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java order and integration domain rule rejections.
     *
     * @param exception the raised order domain rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(OrderRuleException.class)
    public ResponseEntity<ProblemDetail> handleOrderRuleException(
            OrderRuleException exception, HttpServletRequest request) {
        log.info(
                "Order rule rejected the request: code={} message={}",
                exception.getErrorCode(),
                exception.getMessage());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java payment, refund, and COD domain rule rejections.
     *
     * @param exception the raised payment domain rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(PaymentRuleException.class)
    public ResponseEntity<ProblemDetail> handlePaymentRuleException(
            PaymentRuleException exception, HttpServletRequest request) {
        log.info("Payment rule rejected the request: code={}", exception.getErrorCode());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java shipping domain rule rejections.
     *
     * @param exception the raised shipping rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(ShippingRuleException.class)
    public ResponseEntity<ProblemDetail> handleShippingRuleException(
            ShippingRuleException exception, HttpServletRequest request) {
        log.info("Shipping rule rejected the request: code={}", exception.getErrorCode());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java procurement domain rule rejections.
     *
     * @param exception the raised procurement rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(ProcurementRuleException.class)
    public ResponseEntity<ProblemDetail> handleProcurementRuleException(
            ProcurementRuleException exception, HttpServletRequest request) {
        log.info("Procurement rule rejected the request: code={}", exception.getErrorCode());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles pure Java finance, cost, allocation, and reporting domain rule rejections.
     *
     * @param exception the raised finance rule exception
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(FinanceRuleException.class)
    public ResponseEntity<ProblemDetail> handleFinanceRuleException(
            FinanceRuleException exception, HttpServletRequest request) {
        log.info("Finance rule rejected the request: code={}", exception.getErrorCode());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles failures raised by courier adapters.
     *
     * @param exception the raised courier failure
     * @param request the current request
     * @return the RFC 7807 problem detail response
     */
    @ExceptionHandler(CourierException.class)
    public ResponseEntity<ProblemDetail> handleCourierException(
            CourierException exception, HttpServletRequest request) {
        log.info("Courier operation failed: code={}", exception.getErrorCode());
        HttpStatus status = HttpStatus.valueOf(exception.getHttpStatus());
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE
                                        + exception
                                                .getErrorCode()
                                                .toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                exception.getMessage(),
                                request.getRequestURI(),
                                exception.getErrorCode(),
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles a promotion that fights the promotions that are already there.
     *
     * <p>The answer names every conflicting promotion with the variants they share and the SKUs of
     * those variants. The browser can therefore show the fight without a second call and without
     * loading the catalogue first. The status stays 409 and the code stays {@code
     * PROMOTION_CONFLICT}, so the caller reacts to the same code as before.
     *
     * @param exception the raised conflict
     * @param request the current request
     * @return the problem detail response with the conflicts
     */
    @ExceptionHandler(PromotionConflictException.class)
    public ResponseEntity<ProblemDetail> handlePromotionConflict(
            PromotionConflictException exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.CONFLICT;
        log.info(
                "Promotion conflict: code={} message={}",
                exception.getErrorCode(),
                exception.getMessage());
        List<Map<String, Object>> conflicts = new ArrayList<>();
        for (PromotionConflictException.Conflict conflict : exception.getConflicts()) {
            conflicts.add(conflict.toMap());
        }
        ProblemDetail problem =
                ProblemDetail.withConflicts(
                        PROBLEM_TYPE_BASE
                                + exception.getErrorCode().toLowerCase(java.util.Locale.ROOT),
                        status.getReasonPhrase(),
                        status.value(),
                        exception.getMessage(),
                        request.getRequestURI(),
                        exception.getErrorCode(),
                        currentCorrelationId(),
                        Instant.now(clock),
                        conflicts);
        return ResponseEntity.status(status).body(problem);
    }

    /**
     * Handles failed bean validation on request bodies and query parameters.
     *
     * @param exception the raised validation exception
     * @param request the current request
     * @return the problem detail response with per field messages
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(
            MethodArgumentNotValidException exception, HttpServletRequest request) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError fieldError : exception.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
        }
        HttpStatus status = HttpStatus.BAD_REQUEST;
        ProblemDetail problem =
                new ProblemDetail(
                        PROBLEM_TYPE_BASE + "validation-failed",
                        status.getReasonPhrase(),
                        status.value(),
                        "One or more fields are invalid.",
                        request.getRequestURI(),
                        "VALIDATION_FAILED",
                        currentCorrelationId(),
                        Instant.now(clock),
                        fieldErrors,
                        List.of(),
                        List.of());
        return ResponseEntity.status(status).body(problem);
    }

    /**
     * Handles a missing or malformed request parameter.
     *
     * @param exception the raised exception
     * @param request the current request
     * @return the problem detail response
     */
    @ExceptionHandler({
        org.springframework.web.bind.MissingServletRequestParameterException.class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
    })
    public ResponseEntity<ProblemDetail> handleBadRequest(
            Exception exception, HttpServletRequest request) {
        String detail = "Invalid or missing request parameter.";
        if (exception
                instanceof
                org.springframework.web.bind.MissingServletRequestParameterException missing) {
            detail = "Missing required parameter '" + missing.getParameterName() + "'.";
        } else if (exception
                instanceof
                org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
                        mismatch) {
            detail = "Invalid value for parameter '" + mismatch.getName() + "'.";
        }
        HttpStatus status = HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + "bad-request",
                                status.getReasonPhrase(),
                                status.value(),
                                detail,
                                request.getRequestURI(),
                                "BAD_REQUEST",
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /** Handles oversized multipart uploads and chunked JSON bodies cleanly with HTTP 413. */
    @ExceptionHandler({
        org.springframework.web.multipart.MaxUploadSizeExceededException.class,
        RequestSizeLimitFilter.PayloadTooLargeException.class
    })
    public ResponseEntity<ProblemDetail> handlePayloadTooLarge(
            Exception exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.CONTENT_TOO_LARGE;
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + "payload-too-large",
                                status.getReasonPhrase(),
                                status.value(),
                                "The uploaded file or request payload exceeds the maximum allowed size.",
                                request.getRequestURI(),
                                ErrorCodes.PAYLOAD_TOO_LARGE,
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles a request body that is not valid JSON.
     *
     * <p>A broken body is the caller's mistake, not a server fault, so it is answered with the
     * status 400 and the code {@code BAD_REQUEST}. Without this handler the framework would let it
     * reach the catch all below and the caller would see a 500, which would wrongly suggest that
     * the server is broken.
     *
     * @param exception the raised exception
     * @param request the current request
     * @return the problem detail response
     */
    @ExceptionHandler({
        org.springframework.http.converter.HttpMessageNotReadableException.class,
        org.springframework.web.HttpRequestMethodNotSupportedException.class,
        org.springframework.web.HttpMediaTypeNotSupportedException.class
    })
    public ResponseEntity<ProblemDetail> handleUnreadableRequest(
            Exception exception, HttpServletRequest request) {
        Throwable cursor = exception;
        while (cursor != null) {
            if (cursor instanceof RequestSizeLimitFilter.PayloadTooLargeException) {
                return handlePayloadTooLarge(exception, request);
            }
            cursor = cursor.getCause();
        }
        List<String> errors =
                exception instanceof HttpMessageNotReadableException unreadable
                        ? extractSafeUnreadableErrors(unreadable)
                        : List.of();
        HttpStatus status = HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status)
                .body(
                        new ProblemDetail(
                                PROBLEM_TYPE_BASE + "bad-request",
                                status.getReasonPhrase(),
                                status.value(),
                                "The request could not be read. Check the JSON body and the HTTP method.",
                                request.getRequestURI(),
                                ErrorCodes.BAD_REQUEST,
                                currentCorrelationId(),
                                Instant.now(clock),
                                Map.of(),
                                errors,
                                List.of()));
    }

    private List<String> extractSafeUnreadableErrors(HttpMessageNotReadableException exception) {
        Throwable cause = exception.getCause();
        if (cause instanceof UnrecognizedPropertyException unrecognized) {
            String path = buildJacksonPath(unrecognized.getPath());
            String field =
                    !path.isEmpty() ? path : sanitizeFieldName(unrecognized.getPropertyName());
            return List.of(field.isEmpty() ? "unknown field" : field + ": unknown field");
        }
        if (cause instanceof InvalidFormatException invalidFormat) {
            String path = buildJacksonPath(invalidFormat.getPath());
            String expected = describeExpectedType(invalidFormat.getTargetType(), path);
            return List.of(path.isEmpty() ? expected : path + ": " + expected);
        }
        if (cause instanceof MismatchedInputException mismatched) {
            String path = buildJacksonPath(mismatched.getPath());
            String expected = describeExpectedType(mismatched.getTargetType(), path);
            return List.of(path.isEmpty() ? expected : path + ": " + expected);
        }
        if (cause instanceof StreamReadException) {
            return List.of("malformed JSON syntax");
        }
        if (cause instanceof JacksonException jacksonEx) {
            String path = buildJacksonPath(jacksonEx.getPath());
            return List.of(
                    path.isEmpty() ? "invalid request body" : path + ": invalid value or format");
        }
        String rawMessage = exception.getMessage();
        if (rawMessage != null && rawMessage.startsWith("Required request body is missing")) {
            return List.of("request body is required");
        }
        return List.of("invalid request body");
    }

    private static String buildJacksonPath(List<JacksonException.Reference> refs) {
        if (refs == null || refs.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JacksonException.Reference ref : refs) {
            if (ref.getPropertyName() != null) {
                String safeName = sanitizeFieldName(ref.getPropertyName());
                if (!safeName.isEmpty()) {
                    if (!sb.isEmpty()) {
                        sb.append('.');
                    }
                    sb.append(safeName);
                }
            } else if (ref.getIndex() >= 0) {
                sb.append('[').append(ref.getIndex()).append(']');
            }
        }
        return sb.toString();
    }

    private static String sanitizeFieldName(String name) {
        if (name == null) {
            return "";
        }
        String trimmed = name.trim();
        if (trimmed.length() > 64) {
            trimmed = trimmed.substring(0, 64);
        }
        return trimmed.replaceAll("[^A-Za-z0-9_.-]", "");
    }

    private static String describeExpectedType(Class<?> targetType, String fieldPath) {
        if (targetType == null) {
            return "invalid value or format";
        }
        if (targetType.isEnum()) {
            Object[] constants = targetType.getEnumConstants();
            if (constants != null && constants.length > 0) {
                String allowed =
                        Arrays.stream(constants)
                                .map(Object::toString)
                                .collect(Collectors.joining(", "));
                return "expected one of " + allowed;
            }
            return "expected a valid option";
        }
        if (targetType == YearMonth.class
                || (targetType == String.class && isMonthField(fieldPath))) {
            return "expected a month like 2026-12";
        }
        if (targetType == LocalDate.class) {
            return "expected a date like 2026-12-31";
        }
        if (targetType == Instant.class
                || targetType == OffsetDateTime.class
                || targetType == LocalDateTime.class) {
            return "expected an ISO-8601 date-time like 2026-12-31T12:00:00Z";
        }
        if (targetType == UUID.class) {
            return "expected a UUID";
        }
        if (targetType == BigDecimal.class
                || targetType == Double.class
                || targetType == double.class
                || targetType == Float.class
                || targetType == float.class
                || Number.class.isAssignableFrom(targetType)) {
            if (targetType == Integer.class
                    || targetType == int.class
                    || targetType == Long.class
                    || targetType == long.class
                    || targetType == Short.class
                    || targetType == short.class) {
                return "expected a whole number";
            }
            return "expected a number";
        }
        if (targetType == Boolean.class || targetType == boolean.class) {
            return "expected true or false";
        }
        if (Collection.class.isAssignableFrom(targetType) || targetType.isArray()) {
            return "expected a list";
        }
        if (Map.class.isAssignableFrom(targetType)) {
            return "expected a JSON object";
        }
        if (targetType == String.class) {
            return "expected text";
        }
        return "expected a JSON object";
    }

    private static boolean isMonthField(String fieldPath) {
        if (fieldPath == null || fieldPath.isEmpty()) {
            return false;
        }
        String lower = fieldPath.toLowerCase(java.util.Locale.ROOT);
        return lower.equals("month") || lower.endsWith("month");
    }

    /** Handles unknown routes cleanly with HTTP 404 instead of falling through to 500. */
    @ExceptionHandler({
        org.springframework.web.servlet.resource.NoResourceFoundException.class,
        org.springframework.web.servlet.NoHandlerFoundException.class
    })
    public ResponseEntity<ProblemDetail> handleNotFound(
            Exception exception, HttpServletRequest request) {
        HttpStatus status = HttpStatus.NOT_FOUND;
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + "not-found",
                                status.getReasonPhrase(),
                                status.value(),
                                "The requested resource was not found.",
                                request.getRequestURI(),
                                ErrorCodes.NOT_FOUND,
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles anything that was not expected. The detail stays generic so that internal information
     * never leaks to the browser.
     *
     * @param exception the raised exception
     * @param request the current request
     * @return the problem detail response
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(
            Exception exception, HttpServletRequest request) {
        log.error("Unhandled exception while serving {}", request.getRequestURI(), exception);
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + "internal-error",
                                status.getReasonPhrase(),
                                status.value(),
                                "An unexpected error occurred. The correlation id identifies this request in the logs.",
                                request.getRequestURI(),
                                "INTERNAL_ERROR",
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    /**
     * Handles a request that Spring Security refused before it reached a controller.
     *
     * <p>That happens for an unauthenticated request, for a missing or wrong CSRF token and for a
     * request that is not allowed. The answer keeps the RFC 7807 shape, so the frontend always
     * reads the same fields.
     *
     * @param exception the raised exception
     * @param request the current request
     * @return the problem detail response
     */
    @ExceptionHandler({
        org.springframework.security.access.AccessDeniedException.class,
        org.springframework.security.web.csrf.CsrfException.class,
        org.springframework.security.core.AuthenticationException.class
    })
    public ResponseEntity<ProblemDetail> handleSecurity(
            Exception exception, HttpServletRequest request) {
        HttpStatus status;
        String errorCode;
        String detail;
        if (exception instanceof org.springframework.security.web.csrf.CsrfException) {
            status = HttpStatus.FORBIDDEN;
            errorCode = "CSRF_TOKEN_INVALID";
            detail = "The request was refused because the security token was missing or wrong.";
        } else if (exception instanceof org.springframework.security.access.AccessDeniedException) {
            status = HttpStatus.FORBIDDEN;
            errorCode = ErrorCodes.FORBIDDEN;
            detail = "You do not have the permission to do this.";
        } else {
            status = HttpStatus.UNAUTHORIZED;
            errorCode = ErrorCodes.UNAUTHENTICATED;
            detail = "You must sign in to continue.";
        }
        log.info("Spring Security refused the request: code={}", errorCode);
        return ResponseEntity.status(status)
                .body(
                        ProblemDetail.of(
                                PROBLEM_TYPE_BASE + errorCode.toLowerCase(java.util.Locale.ROOT),
                                status.getReasonPhrase(),
                                status.value(),
                                detail,
                                request.getRequestURI(),
                                errorCode,
                                currentCorrelationId(),
                                Instant.now(clock)));
    }

    private String currentCorrelationId() {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        return correlationId == null ? "unknown" : correlationId;
    }
}
