package com.merqo.procurement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.Money;
import com.merqo.procurement.domain.ReceiptValuation.LineCost;
import com.merqo.procurement.domain.ReceivingRules.LineProgress;
import com.merqo.procurement.domain.ReceivingRules.LineValidationResult;

class ReceivingDomainTest {

    @Test
    @DisplayName("allows exact and partial deliveries without notes")
    void exactAndPartial() {
        LineValidationResult partial =
                ReceivingRules.validateLine(
                        20,
                        0,
                        8,
                        new BigDecimal("10"),
                        new BigDecimal("100.00"),
                        new BigDecimal("100.00"),
                        new BigDecimal("5"),
                        null);
        assertFalse(partial.overReceipt());
        assertFalse(partial.priceVarianceExceeded());

        LineValidationResult exact =
                ReceivingRules.validateLine(
                        20,
                        8,
                        12,
                        new BigDecimal("10"),
                        new BigDecimal("100.00"),
                        new BigDecimal("100.00"),
                        new BigDecimal("5"),
                        null);
        assertFalse(exact.overReceipt());
        assertFalse(exact.priceVarianceExceeded());
    }

    @Test
    @DisplayName("enforces over-receipt tolerance and note requirement")
    void overReceiptToleranceAndNote() {
        // ordered 25 with 10% tolerance => floor(2.5) = 2 extra allowed (max 27)
        ProcurementRuleException missingNote =
                assertThrows(
                        ProcurementRuleException.class,
                        () ->
                                ReceivingRules.validateLine(
                                        25,
                                        0,
                                        27,
                                        new BigDecimal("10"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("5"),
                                        "   "));
        assertEquals(ErrorCodes.REASON_REQUIRED, missingNote.getErrorCode());

        LineValidationResult withinWithNote =
                ReceivingRules.validateLine(
                        25,
                        0,
                        27,
                        new BigDecimal("10"),
                        new BigDecimal("100.00"),
                        new BigDecimal("100.00"),
                        new BigDecimal("5"),
                        "Supplier packed 2 extra pieces");
        assertTrue(withinWithNote.overReceipt());

        ProcurementRuleException exceeds =
                assertThrows(
                        ProcurementRuleException.class,
                        () ->
                                ReceivingRules.validateLine(
                                        25,
                                        0,
                                        28,
                                        new BigDecimal("10"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("100.00"),
                                        new BigDecimal("5"),
                                        "Extra"));
        assertEquals(ErrorCodes.RECEIPT_EXCEEDS_ORDERED, exceeds.getErrorCode());
    }

    @Test
    @DisplayName("rejects zero and negative quantities")
    void zeroAndNegativeQuantities() {
        assertEquals(
                ErrorCodes.VALIDATION_FAILED,
                assertThrows(
                                ProcurementRuleException.class,
                                () ->
                                        ReceivingRules.validateLine(
                                                10,
                                                0,
                                                0,
                                                BigDecimal.TEN,
                                                BigDecimal.TEN,
                                                BigDecimal.TEN,
                                                new BigDecimal("5"),
                                                null))
                        .getErrorCode());
        assertEquals(
                ErrorCodes.VALIDATION_FAILED,
                assertThrows(
                                ProcurementRuleException.class,
                                () ->
                                        ReceivingRules.validateLine(
                                                10,
                                                0,
                                                -1,
                                                BigDecimal.TEN,
                                                BigDecimal.TEN,
                                                BigDecimal.TEN,
                                                new BigDecimal("5"),
                                                null))
                        .getErrorCode());
    }

    @Test
    @DisplayName("enforces price variance note at exact threshold boundary")
    void priceVarianceBoundary() {
        // Exact 5% boundary (100 -> 105) does NOT require a note
        LineValidationResult atBoundary =
                ReceivingRules.validateLine(
                        10,
                        0,
                        10,
                        BigDecimal.TEN,
                        new BigDecimal("100.00"),
                        new BigDecimal("105.00"),
                        new BigDecimal("5"),
                        null);
        assertFalse(atBoundary.priceVarianceExceeded());

        // Strictly above 5% (100 -> 105.01) requires a note
        ProcurementRuleException aboveBoundary =
                assertThrows(
                        ProcurementRuleException.class,
                        () ->
                                ReceivingRules.validateLine(
                                        10,
                                        0,
                                        10,
                                        BigDecimal.TEN,
                                        new BigDecimal("100.00"),
                                        new BigDecimal("105.01"),
                                        new BigDecimal("5"),
                                        null));
        assertEquals(ErrorCodes.PRICE_VARIANCE_NOTE_REQUIRED, aboveBoundary.getErrorCode());

        LineValidationResult withNote =
                ReceivingRules.validateLine(
                        10,
                        0,
                        10,
                        BigDecimal.TEN,
                        new BigDecimal("100.00"),
                        new BigDecimal("105.01"),
                        new BigDecimal("5"),
                        "Cotton price increased");
        assertTrue(withNote.priceVarianceExceeded());
    }

    @Test
    @DisplayName("decides next PO status and refuses non-receivable PO status")
    void nextStatusAndReceivableCheck() {
        assertEquals(
                PurchaseOrderStatus.PARTIALLY_RECEIVED,
                ReceivingRules.nextStatus(
                        List.of(new LineProgress(10, 10), new LineProgress(10, 9))));
        assertEquals(
                PurchaseOrderStatus.RECEIVED,
                ReceivingRules.nextStatus(
                        List.of(new LineProgress(10, 10), new LineProgress(10, 11))));

        assertEquals(
                ErrorCodes.PO_NOT_RECEIVABLE,
                assertThrows(
                                ProcurementRuleException.class,
                                () -> ReceivingRules.requireReceivable(PurchaseOrderStatus.DRAFT))
                        .getErrorCode());
    }

    @Test
    @DisplayName("computes ReceiptValuation with shared Money rounding rule (3 x 33.335)")
    void receiptValuationRounding() {
        // Shared Money rule rounds unitCost 33.335 -> 33.34 before multiplying by 3 = 100.02
        Money line1 = ReceiptValuation.lineValue(3, new BigDecimal("33.335"));
        assertEquals(new BigDecimal("100.02"), line1.amount());

        Money total =
                ReceiptValuation.totalValue(
                        List.of(
                                new LineCost(3, new BigDecimal("33.335")),
                                new LineCost(2, new BigDecimal("50.00"))));
        assertEquals(new BigDecimal("200.02"), total.amount());
    }
}
