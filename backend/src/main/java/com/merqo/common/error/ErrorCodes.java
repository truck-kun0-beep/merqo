package com.merqo.common.error;

/**
 * The stable error codes of the Merqo API.
 *
 * <p>Responsibility: name every error code in one place, so that the frontend, the tests and the
 * documentation all agree on the same strings.
 *
 * <p>OOP concept: a class with only constants. It is the single source of truth for the contract
 * between the backend and the frontend.
 */
public final class ErrorCodes {

    /** The caller is not signed in, or the session is no longer valid. */
    public static final String UNAUTHENTICATED = "UNAUTHENTICATED";

    /**
     * The identifier and the password did not match. The message never says which one was wrong.
     */
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";

    /** The account is locked because of too many failed attempts. */
    public static final String ACCOUNT_LOCKED = "ACCOUNT_LOCKED";

    /** Too many requests from this address. */
    public static final String TOO_MANY_REQUESTS = "TOO_MANY_REQUESTS";

    /** The business tenant has been suspended. */
    public static final String TENANT_SUSPENDED = "TENANT_SUSPENDED";

    /** The caller may not do this. */
    public static final String FORBIDDEN = "FORBIDDEN";

    /** The CSRF token was missing or wrong, so the request was refused. */
    public static final String CSRF_TOKEN_INVALID = "CSRF_TOKEN_INVALID";

    /** The record does not exist, or it is outside the caller's scope. */
    public static final String NOT_FOUND = "NOT_FOUND";

    /** The request was not valid. */
    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";

    /** The request contradicts the current state. */
    public static final String CONFLICT = "CONFLICT";

    /** The password does not follow the password policy. */
    public static final String PASSWORD_POLICY = "PASSWORD_POLICY";

    /** The owner account may not be changed by anybody else. */
    public static final String OWNER_PROTECTED = "OWNER_PROTECTED";

    /** The permission is owner only and can never be granted to somebody else. */
    public static final String OWNER_ONLY_PERMISSION = "OWNER_ONLY_PERMISSION";

    /** The location already has an active manager. */
    public static final String PRIMARY_MANAGER_EXISTS = "PRIMARY_MANAGER_EXISTS";

    /** The manager may not delegate this permission. */
    public static final String DELEGATION_NOT_ALLOWED = "DELEGATION_NOT_ALLOWED";

    /** The assignment is not allowed. */
    public static final String ASSIGNMENT_NOT_ALLOWED = "ASSIGNMENT_NOT_ALLOWED";

    /** The location is still in use and may not be deactivated. */
    public static final String LOCATION_IN_USE = "LOCATION_IN_USE";

    /** The user must change the password before doing anything else. */
    public static final String PASSWORD_CHANGE_REQUIRED = "PASSWORD_CHANGE_REQUIRED";

    /** A value already exists. */
    public static final String DUPLICATE_VALUE = "DUPLICATE_VALUE";

    /** The request was malformed. */
    public static final String BAD_REQUEST = "BAD_REQUEST";

    /** A variant may not be active without a primary barcode. */
    public static final String BARCODE_REQUIRED = "BARCODE_REQUIRED";

    /** The barcode is already used by another variant. */
    public static final String BARCODE_IN_USE = "BARCODE_IN_USE";

    /** The barcode does not follow the rules. */
    public static final String BARCODE_INVALID = "BARCODE_INVALID";

    /** No variant carries this barcode. */
    public static final String BARCODE_NOT_FOUND = "BARCODE_NOT_FOUND";

    /** The SKU is already used by another variant. */
    public static final String SKU_IN_USE = "SKU_IN_USE";

    /** The promotion fights another promotion that is already there. */
    public static final String PROMOTION_CONFLICT = "PROMOTION_CONFLICT";

    /** There is not enough stock for what was asked. */
    public static final String INSUFFICIENT_STOCK = "INSUFFICIENT_STOCK";

    /** The transfer may not change into that state. */
    public static final String INVALID_TRANSITION = "INVALID_TRANSITION";

    /** The variant is still in use and may not be deactivated. */
    public static final String VARIANT_IN_USE = "VARIANT_IN_USE";

    /** The category or the brand is still in use and may not be deactivated or deleted. */
    public static final String CATEGORY_IN_USE = "CATEGORY_IN_USE";

    /** The brand is still referenced by products and may not be deleted. */
    public static final String BRAND_IN_USE = "BRAND_IN_USE";

    /** The stock count is not open, so it may not be changed any more. */
    public static final String COUNT_NOT_OPEN = "COUNT_NOT_OPEN";

    /** The import file is not usable. */
    public static final String IMPORT_INVALID = "IMPORT_INVALID";

    /** No open cash session exists for this cashier at this location. */
    public static final String POS_SESSION_REQUIRED = "POS_SESSION_REQUIRED";

    /** The cashier already has an open cash session. */
    public static final String SESSION_ALREADY_OPEN = "SESSION_ALREADY_OPEN";

    /** The cash session is not open. */
    public static final String SESSION_NOT_OPEN = "SESSION_NOT_OPEN";

    /** Manual discount exceeds the cashier's limit without valid manager approval. */
    public static final String DISCOUNT_LIMIT_EXCEEDED = "DISCOUNT_LIMIT_EXCEEDED";

    /** The manager approval PIN or approval token is invalid, expired, or already used. */
    public static final String APPROVAL_INVALID = "APPROVAL_INVALID";

    /** The approval PIN does not follow the PIN policy. */
    public static final String PIN_POLICY = "PIN_POLICY";

    /** Approval PIN attempts are temporarily locked after repeated failures. */
    public static final String PIN_LOCKED = "PIN_LOCKED";

    /** A payment reference is required for the chosen payment method. */
    public static final String PAYMENT_REFERENCE_REQUIRED = "PAYMENT_REFERENCE_REQUIRED";

    /** Cash tendered is less than the bill total. */
    public static final String PAYMENT_INSUFFICIENT = "PAYMENT_INSUFFICIENT";

    /** Full card numbers may never be submitted or stored. */
    public static final String CARD_NUMBER_REJECTED = "CARD_NUMBER_REJECTED";

    /** The mobile banking transaction reference has already been used. */
    public static final String DUPLICATE_REFERENCE = "DUPLICATE_REFERENCE";

    /** The idempotency key was reused with a different request payload. */
    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";

    /** A sale must contain at least one line item. */
    public static final String EMPTY_CART = "EMPTY_CART";

    /** No returnable quantity remains on the sale or selected lines. */
    public static final String ALREADY_RETURNED = "ALREADY_RETURNED";

    /** Requested return quantity exceeds the remaining returnable quantity. */
    public static final String RETURN_QUANTITY_EXCEEDED = "RETURN_QUANTITY_EXCEEDED";

    /** The sale is outside the return window and no override permission was granted. */
    public static final String RETURN_WINDOW_EXPIRED = "RETURN_WINDOW_EXPIRED";

    /** Website HMAC signature or key id is invalid or unknown. */
    public static final String INVALID_SIGNATURE = "INVALID_SIGNATURE";

    /** Website request timestamp is outside the allowed replay window. */
    public static final String SIGNATURE_EXPIRED = "SIGNATURE_EXPIRED";

    /** The integration client has been disabled by the owner. */
    public static final String INTEGRATION_DISABLED = "INTEGRATION_DISABLED";

    /** One or more SKUs on the incoming website order are unknown or inactive. */
    public static final String UNKNOWN_SKU = "UNKNOWN_SKU";

    /** Stated website order total does not match recomputed line/discount/shipping sum. */
    public static final String ORDER_TOTAL_MISMATCH = "ORDER_TOTAL_MISMATCH";

    /** Confirmation requires a valid normalized customer phone number. */
    public static final String INVALID_PHONE = "INVALID_PHONE";

    /** No active warehouse is configured for online order fulfillment. */
    public static final String ONLINE_LOCATION_NOT_SET = "ONLINE_LOCATION_NOT_SET";

    /** Non-answered confirmation calls require an explanatory note. */
    public static final String CALL_NOTE_REQUIRED = "CALL_NOTE_REQUIRED";

    /** Decline or cancel reasons marked OTHER require an explanatory note. */
    public static final String REASON_REQUIRED = "REASON_REQUIRED";

    /** API client exceeded the per-minute request rate limit. */
    public static final String RATE_LIMITED = "RATE_LIMITED";

    /** A payment was attempted on a COD-only order that expects no advance payment. */
    public static final String PAYMENT_NOT_EXPECTED = "PAYMENT_NOT_EXPECTED";

    /** Non-rejected payments would exceed the expected advance or total payable amount. */
    public static final String PAYMENT_EXCEEDS_TOTAL = "PAYMENT_EXCEEDS_TOTAL";

    /** The payment already has an immutable verification decision. */
    public static final String PAYMENT_ALREADY_DECIDED = "PAYMENT_ALREADY_DECIDED";

    /** Confirmed verification amount does not match the recorded payment amount. */
    public static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";

    /** Separate verifier policy prohibits verifying a payment recorded by the same actor. */
    public static final String SELF_VERIFICATION_NOT_ALLOWED = "SELF_VERIFICATION_NOT_ALLOWED";

    /** Automatic provider verification is unavailable in manual payment mode. */
    public static final String VERIFIER_UNAVAILABLE = "VERIFIER_UNAVAILABLE";

    /** Requested refund exceeds the remaining refundable verified paid amount. */
    public static final String REFUND_EXCEEDS_PAID = "REFUND_EXCEEDS_PAID";

    /** Non-owner requester cannot approve or reject their own refund request. */
    public static final String SELF_APPROVAL_NOT_ALLOWED = "SELF_APPROVAL_NOT_ALLOWED";

    /** COD collection attempted on an order with zero expected COD amount. */
    public static final String COD_NOT_EXPECTED = "COD_NOT_EXPECTED";

    /** COD collection or settlement line exceeds expected or unsettled courier balance. */
    public static final String COD_EXCEEDS_EXPECTED = "COD_EXCEEDS_EXPECTED";

    /** Settlement received amount differs from expected net without an explanatory note. */
    public static final String SETTLEMENT_MISMATCH = "SETTLEMENT_MISMATCH";

    /** The payment of the order is not settled, so the order may not be shipped yet. */
    public static final String PAYMENT_NOT_READY = "PAYMENT_NOT_READY";

    /** The courier has no credentials, so a parcel may not be booked with it. */
    public static final String COURIER_NOT_CONFIGURED = "COURIER_NOT_CONFIGURED";

    /** The courier could not be reached, so the outcome of the booking is unknown. */
    public static final String COURIER_UNAVAILABLE = "COURIER_UNAVAILABLE";

    /** The courier refused the request because something in it was wrong. */
    public static final String COURIER_REJECTED = "COURIER_REJECTED";

    /** The credentials of the courier were refused. */
    public static final String COURIER_AUTH_FAILED = "COURIER_AUTH_FAILED";

    /** The courier needs city, zone and area identifiers that were not given. */
    public static final String COURIER_LOCATION_REQUIRED = "COURIER_LOCATION_REQUIRED";

    /** The order already has an active shipment, so it may not be booked again. */
    public static final String SHIPMENT_EXISTS = "SHIPMENT_EXISTS";

    /** The order has an active shipment, so it may not be cancelled. */
    public static final String SHIPMENT_ACTIVE = "SHIPMENT_ACTIVE";

    /** The shipment is not active any more. */
    public static final String SHIPMENT_NOT_ACTIVE = "SHIPMENT_NOT_ACTIVE";

    /** The shipment may not be cancelled any more. */
    public static final String SHIPMENT_NOT_CANCELLABLE = "SHIPMENT_NOT_CANCELLABLE";

    /** A booking attempt for this order is still running. */
    public static final String BOOKING_IN_PROGRESS = "BOOKING_IN_PROGRESS";

    /** The outcome of a booking attempt is unknown, so the parcel must be checked first. */
    public static final String BOOKING_OUTCOME_UNKNOWN = "BOOKING_OUTCOME_UNKNOWN";

    /** The requested status may not follow the current status of the shipment. */
    public static final String STATUS_NOT_ALLOWED = "STATUS_NOT_ALLOWED";

    /** The shipment was refreshed too recently. */
    public static final String REFRESH_TOO_SOON = "REFRESH_TOO_SOON";

    /** The supplier is inactive and cannot receive new purchase orders. */
    public static final String SUPPLIER_INACTIVE = "SUPPLIER_INACTIVE";

    /** The supplier has a non-zero balance and cannot be deactivated. */
    public static final String SUPPLIER_HAS_BALANCE = "SUPPLIER_HAS_BALANCE";

    /** The supplier has open purchase orders and cannot be deactivated. */
    public static final String SUPPLIER_HAS_OPEN_ORDERS = "SUPPLIER_HAS_OPEN_ORDERS";

    /** A purchase order must contain at least one line. */
    public static final String PO_EMPTY = "PO_EMPTY";

    /** Only draft purchase orders can be edited. */
    public static final String PO_NOT_EDITABLE = "PO_NOT_EDITABLE";

    /** A purchase order line is invalid or duplicated. */
    public static final String PO_LINE_INVALID = "PO_LINE_INVALID";

    /** The purchase order is not in a receivable state. */
    public static final String PO_NOT_RECEIVABLE = "PO_NOT_RECEIVABLE";

    /** The received quantity exceeds the ordered quantity plus allowed tolerance. */
    public static final String RECEIPT_EXCEEDS_ORDERED = "RECEIPT_EXCEEDS_ORDERED";

    /** A price variance above the allowed threshold requires an explanatory note. */
    public static final String PRICE_VARIANCE_NOTE_REQUIRED = "PRICE_VARIANCE_NOTE_REQUIRED";

    /** A challan or supplier invoice number was already recorded for this supplier. */
    public static final String DUPLICATE_SUPPLIER_INVOICE = "DUPLICATE_SUPPLIER_INVOICE";

    /** A supplier opening balance is only allowed once for the owner on an empty ledger. */
    public static final String OPENING_BALANCE_NOT_ALLOWED = "OPENING_BALANCE_NOT_ALLOWED";

    /** A supplier payment creating an advance requires an explanatory note. */
    public static final String PAYMENT_NOTE_REQUIRED = "PAYMENT_NOTE_REQUIRED";

    /** The requested business date range is missing or inverted. */
    public static final String INVALID_RANGE = "INVALID_RANGE";

    /** The requested reporting date range exceeds the maximum allowed window of 366 days. */
    public static final String RANGE_TOO_LARGE = "RANGE_TOO_LARGE";

    /** A cost month text does not match YYYY-MM. */
    public static final String COST_MONTH_INVALID = "COST_MONTH_INVALID";

    /** A cost edit requires an explanatory note under the edit policy. */
    public static final String COST_NOTE_REQUIRED = "COST_NOTE_REQUIRED";

    /** The cost category does not exist or cannot be used for this entry. */
    public static final String COST_CATEGORY_UNKNOWN = "COST_CATEGORY_UNKNOWN";

    /** A central-cost allocation rule or custom split percentages are invalid. */
    public static final String ALLOCATION_INVALID = "ALLOCATION_INVALID";

    /** A capital entry type, amount, or note is invalid. */
    public static final String CAPITAL_ENTRY_INVALID = "CAPITAL_ENTRY_INVALID";

    /** The request payload exceeded the allowed byte limit. */
    public static final String PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE";

    /** Something unexpected happened. */
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";

    private ErrorCodes() {
        // This class only holds constants.
    }
}
