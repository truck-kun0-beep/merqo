package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

import com.merqo.common.error.ErrorCodes;

/**
 * Pure Java rules for receiving goods against a purchase order.
 *
 * <p>Responsibility: enforce receivable PO state, positive receive quantities, over-receipt
 * tolerance ({@code outstanding + floor(ordered * tolerance%)}), over-receipt explanatory notes,
 * price-variance explanatory notes, and determine the resulting PO status. Works purely on numbers,
 * strings, and enums.
 *
 * <p>OOP concept: <b>Single Responsibility &amp; Pure Function</b> — isolates all receiving
 * arithmetic and note policies from inventory, JPA, and HTTP layers.
 */
public final class ReceivingRules {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private ReceivingRules() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Result of validating one receipt line.
     *
     * @param overReceipt {@code true} when total received exceeds ordered quantity
     * @param priceVarianceExceeded {@code true} when unit cost differs from PO cost by more than
     *     the allowed percentage
     */
    public record LineValidationResult(boolean overReceipt, boolean priceVarianceExceeded) {}

    /**
     * Ordered and updated received quantities for deciding the next PO status.
     *
     * @param ordered quantity ordered on the PO line
     * @param totalReceivedAfter total received after applying the current receipt
     */
    public record LineProgress(int ordered, int totalReceivedAfter) {}

    /**
     * Ensures the PO is currently in a receivable state.
     *
     * @param status current PO status
     */
    public static void requireReceivable(PurchaseOrderStatus status) {
        if (status == null || !status.isReceivable()) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_NOT_RECEIVABLE,
                    409,
                    "Purchase order in status " + status + " cannot receive goods.");
        }
    }

    /**
     * Validates a single line being received.
     *
     * @param ordered quantity ordered on the PO line
     * @param alreadyReceived quantity already received before this receipt
     * @param receiveQuantity quantity being received now
     * @param overReceiptTolerancePercent {@code procurement.over_receipt_tolerance_percent}
     *     (0..100)
     * @param poUnitCost unit cost on the PO line
     * @param receivedUnitCost effective unit cost for this receipt line
     * @param priceVariancePercent {@code procurement.price_variance_percent} (0..100)
     * @param note line note or receipt-level note (required when over-receiving or exceeding price
     *     variance)
     * @return validation flags indicating whether over-receipt or variance occurred
     */
    public static LineValidationResult validateLine(
            int ordered,
            int alreadyReceived,
            int receiveQuantity,
            BigDecimal overReceiptTolerancePercent,
            BigDecimal poUnitCost,
            BigDecimal receivedUnitCost,
            BigDecimal priceVariancePercent,
            String note) {
        if (ordered <= 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_LINE_INVALID, 422, "Ordered quantity must be positive.");
        }
        if (receiveQuantity <= 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Received quantity must be greater than zero.");
        }
        Objects.requireNonNull(overReceiptTolerancePercent, "Tolerance percent is required");
        Objects.requireNonNull(poUnitCost, "PO unit cost is required");
        Objects.requireNonNull(receivedUnitCost, "Received unit cost is required");
        Objects.requireNonNull(priceVariancePercent, "Price variance percent is required");
        if (receivedUnitCost.signum() < 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED, 422, "Received unit cost must not be negative.");
        }

        int outstanding = ordered - alreadyReceived;
        long allowedExtra =
                BigDecimal.valueOf(ordered)
                        .multiply(overReceiptTolerancePercent)
                        .divide(ONE_HUNDRED, 0, RoundingMode.FLOOR)
                        .longValueExact();
        long maxReceivable = (long) outstanding + allowedExtra;
        if ((long) receiveQuantity > maxReceivable) {
            throw new ProcurementRuleException(
                    ErrorCodes.RECEIPT_EXCEEDS_ORDERED,
                    422,
                    "Received quantity exceeds ordered quantity plus allowed tolerance.");
        }

        boolean overReceipt = (long) receiveQuantity > (long) outstanding;
        boolean hasNote = note != null && !note.isBlank();
        if (overReceipt && !hasNote) {
            throw new ProcurementRuleException(
                    ErrorCodes.REASON_REQUIRED,
                    422,
                    "An explanatory note is required when receiving more than the outstanding quantity.");
        }

        boolean varianceExceeded =
                exceedsPriceVariance(poUnitCost, receivedUnitCost, priceVariancePercent);
        if (varianceExceeded && !hasNote) {
            throw new ProcurementRuleException(
                    ErrorCodes.PRICE_VARIANCE_NOTE_REQUIRED,
                    422,
                    "A note is required when the unit cost differs from the PO price by more than "
                            + priceVariancePercent.stripTrailingZeros().toPlainString()
                            + "%.");
        }

        return new LineValidationResult(overReceipt, varianceExceeded);
    }

    /**
     * Decides whether the PO becomes {@link PurchaseOrderStatus#RECEIVED} or {@link
     * PurchaseOrderStatus#PARTIALLY_RECEIVED}.
     *
     * @param lines progress of all PO lines after applying the receipt
     * @return next PO status
     */
    public static PurchaseOrderStatus nextStatus(List<LineProgress> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("PO lines must not be empty.");
        }
        boolean allComplete =
                lines.stream().allMatch(line -> line.totalReceivedAfter() >= line.ordered());
        return allComplete ? PurchaseOrderStatus.RECEIVED : PurchaseOrderStatus.PARTIALLY_RECEIVED;
    }

    /**
     * Checks whether {@code receivedUnitCost} differs from {@code poUnitCost} by strictly more than
     * {@code variancePercent}%.
     */
    public static boolean exceedsPriceVariance(
            BigDecimal poUnitCost, BigDecimal receivedUnitCost, BigDecimal variancePercent) {
        BigDecimal diff = receivedUnitCost.subtract(poUnitCost).abs();
        if (poUnitCost.signum() == 0) {
            return diff.signum() > 0;
        }
        BigDecimal scaledDiff = diff.multiply(ONE_HUNDRED);
        BigDecimal allowedScaled = poUnitCost.multiply(variancePercent);
        return scaledDiff.compareTo(allowedScaled) > 0;
    }
}
