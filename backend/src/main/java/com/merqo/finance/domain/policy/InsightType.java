package com.merqo.finance.domain.policy;

/**
 * All 15 Action Center rule categories supported by Merqo.
 *
 * <p>Responsibility: enumerate every rule identifier in one closed type.
 *
 * <p>OOP concept: <b>Closed Enumeration</b> — ensures rule implementations, filters, and UI routes
 * agree on exact type names.
 */
public enum InsightType {
    RESTOCK_NOW,
    DEAD_STOCK,
    MARGIN_DROPPING,
    SUPPLIER_PRICE_RISE,
    WEAK_BRANCH,
    ORDER_FOLLOW_UP,
    HIGH_REFUSAL_RISK,
    COD_GAP,
    UNUSUAL_ADJUSTMENT,
    PAYMENT_OVERDUE,
    SHIPPING_EXCEPTION,
    REFUND_DUE,
    SUPPLIER_OVERDUE,
    PO_AWAITING_APPROVAL,
    BELOW_COST_PRICE
}
