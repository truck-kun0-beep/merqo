package com.merqo.procurement.domain;

import java.math.BigDecimal;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.Money;

/**
 * Pure Java rules for recording a supplier's opening payable or advance balance.
 *
 * <p>Responsibility: enforce that only the owner may set an opening balance, only once per
 * supplier, only while the supplier has no ledger entries, with a positive amount and a required
 * explanatory note free of card numbers.
 *
 * <p>OOP concept: <b>Policy Object &amp; Fail Fast</b> — validates owner privilege and ledger
 * preconditions before persistence.
 */
public final class OpeningBalanceRules {

    private OpeningBalanceRules() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Validates an opening balance request.
     *
     * @param isOwner whether the caller is the owner
     * @param existingLedgerEntriesCount number of existing ledger rows for this supplier
     * @param type {@link LedgerEntryType#OPENING_PAYABLE} or {@link
     *     LedgerEntryType#OPENING_ADVANCE}
     * @param rawAmount positive opening balance amount
     * @param note required explanatory note
     * @return validated {@link Money} amount
     */
    public static Money validate(
            boolean isOwner,
            long existingLedgerEntriesCount,
            LedgerEntryType type,
            BigDecimal rawAmount,
            String note) {
        if (!isOwner) {
            throw new ProcurementRuleException(
                    ErrorCodes.FORBIDDEN,
                    403,
                    "Only the owner can record a supplier opening balance.");
        }
        if (existingLedgerEntriesCount > 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.OPENING_BALANCE_NOT_ALLOWED,
                    409,
                    "Opening balance can only be recorded once while the supplier has no ledger entries.");
        }
        if (type != LedgerEntryType.OPENING_PAYABLE && type != LedgerEntryType.OPENING_ADVANCE) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Opening balance type must be OPENING_PAYABLE or OPENING_ADVANCE.");
        }
        if (rawAmount == null || rawAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Opening balance amount must be greater than zero.");
        }
        Money amount = Money.of(rawAmount);
        if (amount.isZero() || amount.isNegative()) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Opening balance amount must be greater than zero.");
        }
        if (note == null || note.isBlank()) {
            throw new ProcurementRuleException(
                    ErrorCodes.REASON_REQUIRED,
                    422,
                    "A note is required when recording an opening balance.");
        }
        SupplierPaymentRules.rejectCardNumberInText(note);
        return amount;
    }
}
