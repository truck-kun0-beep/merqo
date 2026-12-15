/**
 * Maps backend RFC 7807 `errorCode` values to clear, user-facing messages for POS,
 * approval PIN, and inspection workflows.
 */
const STATIC_ERROR_MESSAGES: Readonly<Record<string, string>> = {
  POS_SESSION_REQUIRED: 'Open a cash session for this branch before making a sale or return.',
  SESSION_ALREADY_OPEN: 'A cash session is already open at this branch.',
  SESSION_NOT_OPEN: 'This cash session is already closed or not open.',
  DISCOUNT_LIMIT_EXCEEDED:
    'Discount exceeds your limit. Request manager approval to continue.',
  APPROVAL_INVALID: 'Manager approval PIN or token is invalid, expired, or already used.',
  PAYMENT_REFERENCE_REQUIRED:
    'Enter a payment reference (TrxID or approval code) for this payment method.',
  PAYMENT_INSUFFICIENT: 'Payment amount is less than the sale total.',
  CARD_NUMBER_REJECTED:
    'Do not enter a full card number. Enter only the last 4 digits or an approval code.',
  DUPLICATE_REFERENCE: 'This payment reference (TrxID) is already in use on another sale or order.',
  IDEMPOTENCY_CONFLICT:
    'A different request was already processed with this idempotency key. Refresh and check before retrying.',
  EMPTY_CART: 'Add at least one item to the cart before completing a sale.',
  ALREADY_RETURNED: 'This item or receipt has already been fully returned.',
  RETURN_QUANTITY_EXCEEDED:
    'Return quantity exceeds the remaining returnable quantity on this sale.',
  RETURN_WINDOW_EXPIRED: 'The return window for this sale has expired.',
  INVALID_SIGNATURE: 'Integration API signature or key is invalid.',
  SIGNATURE_EXPIRED: 'Request timestamp is outside the allowed signature window.',
  INTEGRATION_DISABLED: 'This integration API client has been disabled by the owner.',
  UNKNOWN_SKU: 'One or more product SKUs are unknown or inactive.',
  INVALID_PHONE: 'Enter a valid Bangladeshi mobile number (e.g. 01712345678).',
  ONLINE_LOCATION_NOT_SET:
    'No active fulfillment warehouse is configured. Enable one under Locations.',
  CALL_NOTE_REQUIRED: 'Enter a call note when the customer does not answer normally.',
  REASON_REQUIRED: 'Please provide an explanatory note when selecting OTHER.',
  RATE_LIMITED: 'API client exceeded the 60 requests/minute rate limit. Wait briefly and retry.',
  PAYMENT_NOT_EXPECTED: 'This COD-only order does not accept an advance payment.',
  PAYMENT_ALREADY_DECIDED: 'This payment already has an immutable verification decision.',
  SELF_VERIFICATION_NOT_ALLOWED:
    'Separate verifier policy prevents verifying a payment you recorded yourself.',
  VERIFIER_UNAVAILABLE:
    'Automatic provider verification is disabled in manual payment mode.',
  SELF_APPROVAL_NOT_ALLOWED: 'You cannot approve or reject your own refund request.',
  COD_NOT_EXPECTED: 'This order does not expect any Cash on Delivery collection.',
  SETTLEMENT_MISMATCH:
    'Received settlement amount differs from expected net. Add an explanatory note to record the variance.',
  PAYMENT_NOT_READY:
    'Order payment requirements are not yet satisfied. Verify advance or full prepayment before shipping.',
  COURIER_NOT_CONFIGURED:
    'Live credentials for this courier are not configured. Configure environment credentials or enter a manual consignment.',
  COURIER_UNAVAILABLE:
    'The courier service timed out or could not be reached. Retry using the same key or check booking status.',
  COURIER_REJECTED: 'The courier rejected this booking payload. Review recipient details and retry.',
  COURIER_AUTH_FAILED:
    'Courier authentication failed. Ask the owner to verify courier API credentials.',
  COURIER_LOCATION_REQUIRED:
    'Select a courier city and zone before booking a Pathao shipment.',
  SHIPMENT_EXISTS: 'This order already has an active shipment.',
  SHIPMENT_ACTIVE:
    'Cannot modify or cancel the order while an active shipment exists. Cancel the shipment first.',
  SHIPMENT_NOT_ACTIVE: 'This shipment is no longer active.',
  SHIPMENT_NOT_CANCELLABLE:
    'This shipment can no longer be cancelled because pickup or transit has already started.',
  BOOKING_IN_PROGRESS: 'A courier booking request for this order is currently in flight.',
  BOOKING_OUTCOME_UNKNOWN:
    'The previous courier booking attempt timed out with an uncertain result. Run Check with courier before retrying.',
  STATUS_NOT_ALLOWED: 'This status override or progression transition is not allowed for the parcel.',
  REFRESH_TOO_SOON:
    'Status was refreshed just now. Wait 30 seconds before querying the courier again.',
  SUPPLIER_INACTIVE: 'This supplier is inactive. Reactivate it before creating a purchase order.',
  SUPPLIER_HAS_BALANCE:
    'Cannot deactivate a supplier while it has a non-zero payable or advance balance.',
  SUPPLIER_HAS_OPEN_ORDERS:
    'Cannot deactivate a supplier while approved, sent, or partially received purchase orders exist.',
  PO_EMPTY: 'Add at least one product line before saving a purchase order.',
  PO_NOT_EDITABLE: 'Only draft purchase orders can be edited.',
  PO_LINE_INVALID: 'Check purchase order line quantities and unit costs.',
  PO_NOT_RECEIVABLE: 'This purchase order is not in a receivable status.',
  RECEIPT_EXCEEDS_ORDERED:
    'Received quantity exceeds the remaining outstanding quantity and over-receipt tolerance.',
  PRICE_VARIANCE_NOTE_REQUIRED:
    'Unit cost differs from the PO price beyond the allowed variance. Add an explanatory note.',
  DUPLICATE_SUPPLIER_INVOICE:
    'This challan / supplier invoice number was already recorded for this supplier.',
  OPENING_BALANCE_NOT_ALLOWED:
    'Opening balance can only be recorded by the owner once on an empty supplier ledger.',
  PAYMENT_NOTE_REQUIRED:
    'Enter an explanatory note when payment exceeds the current payable (recorded as an advance).',
  INVALID_TRANSITION: 'This action is not allowed in the current purchase order status.',
  PRIMARY_MANAGER_EXISTS:
    'This location already has a primary manager. Confirm replacement to assign this manager.',
  INVALID_RANGE: 'Check the selected date range: start date must not be after end date.',
  RANGE_TOO_LARGE: 'Date range cannot exceed 366 days.',
  COST_MONTH_INVALID: 'Enter a valid billing month (YYYY-MM).',
  COST_NOTE_REQUIRED:
    'An explanatory note is required when changing a cost by more than 50% or editing an older month.',
  COST_CATEGORY_UNKNOWN: 'Selected cost category was not found.',
  ALLOCATION_INVALID:
    'Check the allocation rule: custom percentages across active locations must sum to 100.00%.',
  CAPITAL_ENTRY_INVALID: 'Capital entries require a positive amount and an explanatory note.',
}

/**
 * Resolves a human-friendly error message from a backend `errorCode` and `detail`.
 *
 * Server details for policy/rate-limit/stock errors (`PIN_POLICY`, `PIN_LOCKED`,
 * `INSUFFICIENT_STOCK`) are preserved when available so exact limits and counts remain visible.
 */
export function resolveApiErrorMessage(
  errorCode: string | undefined,
  fallbackDetail: string,
): string {
  if (!errorCode) {
    return fallbackDetail
  }

  const staticMessage = STATIC_ERROR_MESSAGES[errorCode]
  if (staticMessage) {
    return staticMessage
  }

  switch (errorCode) {
    case 'PIN_POLICY':
      return fallbackDetail || 'Approval PIN does not meet security policy requirements.'
    case 'PIN_LOCKED':
      return (
        fallbackDetail ||
        'Approval PIN entry is temporarily locked after repeated failures. Try again later.'
      )
    case 'INSUFFICIENT_STOCK':
      return fallbackDetail || 'Not enough sellable stock available at this location.'
    case 'ORDER_TOTAL_MISMATCH':
      return fallbackDetail || 'Order grand total does not match line subtotal, discount, and shipping.'
    case 'PAYMENT_EXCEEDS_TOTAL':
      return fallbackDetail || 'Recorded payments would exceed the order expected prepayment or total.'
    case 'AMOUNT_MISMATCH':
      return fallbackDetail || 'Confirmed amount must match the recorded payment amount.'
    case 'REFUND_EXCEEDS_PAID':
      return fallbackDetail || 'Refund amount exceeds the remaining refundable verified payment balance.'
    case 'COD_EXCEEDS_EXPECTED':
      return fallbackDetail || 'Amount exceeds remaining expected COD or unsettled courier balance.'
    case 'ASSIGNMENT_NOT_ALLOWED':
      return (
        fallbackDetail ||
        'This location assignment is not allowed for the selected account or location type.'
      )
    case 'CATEGORY_IN_USE':
      return (
        fallbackDetail ||
        'This category or brand still has active products. Deactivate or move those products first.'
      )
    case 'BRAND_IN_USE':
      return (
        fallbackDetail ||
        'This brand still has products referencing it. Deactivate it instead.'
      )
    case 'DUPLICATE_VALUE':
      return fallbackDetail || 'A record with that name already exists.'
    default:
      return fallbackDetail
  }
}

export const MAPPED_POS_ERROR_CODES = [
  'POS_SESSION_REQUIRED',
  'SESSION_ALREADY_OPEN',
  'SESSION_NOT_OPEN',
  'DISCOUNT_LIMIT_EXCEEDED',
  'APPROVAL_INVALID',
  'PIN_POLICY',
  'PIN_LOCKED',
  'PAYMENT_REFERENCE_REQUIRED',
  'PAYMENT_INSUFFICIENT',
  'CARD_NUMBER_REJECTED',
  'DUPLICATE_REFERENCE',
  'IDEMPOTENCY_CONFLICT',
  'EMPTY_CART',
  'ALREADY_RETURNED',
  'RETURN_QUANTITY_EXCEEDED',
  'RETURN_WINDOW_EXPIRED',
  'INSUFFICIENT_STOCK',
] as const

export const MAPPED_ORDER_ERROR_CODES = [
  'INVALID_SIGNATURE',
  'SIGNATURE_EXPIRED',
  'INTEGRATION_DISABLED',
  'UNKNOWN_SKU',
  'ORDER_TOTAL_MISMATCH',
  'INVALID_PHONE',
  'ONLINE_LOCATION_NOT_SET',
  'CALL_NOTE_REQUIRED',
  'REASON_REQUIRED',
  'RATE_LIMITED',
] as const

export const MAPPED_PAYMENT_ERROR_CODES = [
  'PAYMENT_NOT_EXPECTED',
  'PAYMENT_EXCEEDS_TOTAL',
  'PAYMENT_ALREADY_DECIDED',
  'AMOUNT_MISMATCH',
  'SELF_VERIFICATION_NOT_ALLOWED',
  'VERIFIER_UNAVAILABLE',
  'REFUND_EXCEEDS_PAID',
  'SELF_APPROVAL_NOT_ALLOWED',
  'COD_NOT_EXPECTED',
  'COD_EXCEEDS_EXPECTED',
  'SETTLEMENT_MISMATCH',
] as const

export const MAPPED_SHIPPING_ERROR_CODES = [
  'PAYMENT_NOT_READY',
  'COURIER_NOT_CONFIGURED',
  'COURIER_UNAVAILABLE',
  'COURIER_REJECTED',
  'COURIER_AUTH_FAILED',
  'COURIER_LOCATION_REQUIRED',
  'SHIPMENT_EXISTS',
  'SHIPMENT_ACTIVE',
  'SHIPMENT_NOT_ACTIVE',
  'SHIPMENT_NOT_CANCELLABLE',
  'BOOKING_IN_PROGRESS',
  'BOOKING_OUTCOME_UNKNOWN',
  'STATUS_NOT_ALLOWED',
  'REFRESH_TOO_SOON',
] as const

export const MAPPED_PROCUREMENT_ERROR_CODES = [
  'SUPPLIER_INACTIVE',
  'SUPPLIER_HAS_BALANCE',
  'SUPPLIER_HAS_OPEN_ORDERS',
  'PO_EMPTY',
  'PO_NOT_EDITABLE',
  'PO_LINE_INVALID',
  'PO_NOT_RECEIVABLE',
  'RECEIPT_EXCEEDS_ORDERED',
  'PRICE_VARIANCE_NOTE_REQUIRED',
  'DUPLICATE_SUPPLIER_INVOICE',
  'OPENING_BALANCE_NOT_ALLOWED',
  'PAYMENT_NOTE_REQUIRED',
  'INVALID_TRANSITION',
  'SELF_APPROVAL_NOT_ALLOWED',
  'DUPLICATE_REFERENCE',
  'CARD_NUMBER_REJECTED',
  'REASON_REQUIRED',
  'IDEMPOTENCY_CONFLICT',
] as const
