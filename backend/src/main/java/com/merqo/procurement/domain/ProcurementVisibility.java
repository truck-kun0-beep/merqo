package com.merqo.procurement.domain;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;

/**
 * Pure Java visibility rules for procurement money and supplier ledger access.
 *
 * <p>Responsibility: decide whether a caller may see purchase money fields (unit costs, line
 * values, totals, price statistics, agreed prices), see the supplier ledger/balances/aging, or
 * override a receipt unit cost.
 *
 * <p>OOP concept: <b>Single Responsibility &amp; Policy Object</b> — keeps money-gating rules in
 * one place so services, DTO mappers, and tests apply the exact same criteria.
 */
public final class ProcurementVisibility {

    private ProcurementVisibility() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether the caller may see purchase prices, totals, agreed prices, and price statistics.
     *
     * <p>True for the owner or a holder of {@code PO_CREATE}, {@code PO_APPROVE}, or {@code
     * SUPPLIER_PAYMENT_RECORD}.
     *
     * @param context the caller's access context (nullable)
     * @return {@code true} when purchase money fields are visible
     */
    public static boolean canSeePurchaseMoney(AccessContext context) {
        if (context == null) {
            return false;
        }
        return context.isOwner()
                || context.can(Permission.PO_CREATE)
                || context.can(Permission.PO_APPROVE)
                || context.can(Permission.SUPPLIER_PAYMENT_RECORD);
    }

    /**
     * Whether the caller may read supplier balances, ledger entries, payments, and payables aging.
     *
     * <p>True for the owner or a holder of {@code SUPPLIER_PAYMENT_RECORD}.
     *
     * @param context the caller's access context (nullable)
     * @return {@code true} when supplier ledger data is visible
     */
    public static boolean canSeeLedger(AccessContext context) {
        if (context == null) {
            return false;
        }
        return context.isOwner() || context.can(Permission.SUPPLIER_PAYMENT_RECORD);
    }

    /**
     * Whether the caller may override a PO line unit cost during goods receiving.
     *
     * <p>True only for the owner or a holder of {@code PO_APPROVE}.
     *
     * @param context the caller's access context (nullable)
     * @return {@code true} when receipt unit cost override is permitted
     */
    public static boolean canOverrideReceiptCost(AccessContext context) {
        if (context == null) {
            return false;
        }
        return context.isOwner() || context.can(Permission.PO_APPROVE);
    }
}
