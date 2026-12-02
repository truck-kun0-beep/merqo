package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.merqo.common.error.ErrorCodes;

/**
 * Pure Java validator for purchase order creation and draft edits.
 *
 * <p>Responsibility: validate supplier and destination activity, line count bounds (1..100),
 * variant uniqueness and activity, positive whole-number quantities, and non-negative unit costs.
 *
 * <p>OOP concept: <b>Validator &amp; Fail Fast</b> — evaluates every invariant before any database
 * mutation occurs.
 */
public final class PurchaseOrderValidator {

    /** Maximum number of distinct variant lines permitted on a single purchase order. */
    public static final int MAX_LINES = 100;

    private PurchaseOrderValidator() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Validated representation of a single purchase order line.
     *
     * @param variantId variant id
     * @param variantActive whether the variant is currently active
     * @param quantity ordered whole units (&gt; 0)
     * @param unitCost unit cost (&gt;= 0)
     */
    public record LineInput(
            UUID variantId, boolean variantActive, int quantity, BigDecimal unitCost) {}

    /**
     * Validates a purchase order draft payload.
     *
     * @param supplierActive whether the supplier is active
     * @param destinationLocationActive whether the destination location is active
     * @param lines draft lines
     */
    public static void validateDraft(
            boolean supplierActive, boolean destinationLocationActive, List<LineInput> lines) {
        if (!supplierActive) {
            throw new ProcurementRuleException(
                    ErrorCodes.SUPPLIER_INACTIVE,
                    422,
                    "Cannot create or update a purchase order for an inactive supplier.");
        }
        if (!destinationLocationActive) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED, 422, "Destination location must be active.");
        }
        if (lines == null || lines.isEmpty()) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_EMPTY, 422, "Purchase order must contain at least one line.");
        }
        if (lines.size() > MAX_LINES) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Purchase order cannot have more than " + MAX_LINES + " lines.");
        }

        Set<UUID> seenVariants = new HashSet<>();
        for (LineInput line : lines) {
            if (line == null || line.variantId() == null) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Variant id is required on each line.");
            }
            if (!seenVariants.add(line.variantId())) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID,
                        422,
                        "Duplicate variant in purchase order lines; combine quantities into one line.");
            }
            if (!line.variantActive()) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Inactive variants cannot be ordered.");
            }
            if (line.quantity() <= 0) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID,
                        422,
                        "Order quantity must be a positive whole number.");
            }
            if (line.unitCost() == null || line.unitCost().signum() < 0) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Unit cost must not be negative.");
            }
        }
    }
}
