package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.Money;
import com.merqo.pos.domain.PaymentRules;

/**
 * Pure Java validation rules for supplier payments, adjustments, and card-number-like text guards.
 *
 * <p>Responsibility: validate supplier payment methods, positive amounts, reference formatting (4
 * to 30 letters, digits, or dashes, upper-cased; required for all methods except {@code CASH}),
 * reject card-number-like text in references and notes ({@code CARD_NUMBER_REJECTED}), and require
 * a note when a payment exceeds the current payable (creating an advance).
 *
 * <p>OOP concept: <b>Single Responsibility &amp; Value Object</b> — returns an immutable validated
 * payment record with normalized reference.
 */
public final class SupplierPaymentRules {

    private static final Pattern REFERENCE_PATTERN = Pattern.compile("^[A-Z0-9-]{4,30}$");
    private static final Pattern DIGIT_RUN_PATTERN = Pattern.compile("[0-9][0-9\\s-]{10,}[0-9]");

    private SupplierPaymentRules() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Validated and normalized supplier payment inputs.
     *
     * @param method payment method
     * @param amount positive payment amount
     * @param normalizedReference upper-cased reference (4..30 chars) or {@code null} for cash
     * @param createsAdvance {@code true} when amount exceeds current payable
     */
    public record ValidatedPayment(
            SupplierPaymentMethod method,
            Money amount,
            String normalizedReference,
            boolean createsAdvance) {}

    /**
     * Validates a supplier payment against current payable and reference/PAN rules.
     *
     * @param method payment method
     * @param rawAmount payment amount (&gt; 0)
     * @param rawReference optional for {@code CASH}, required otherwise
     * @param note optional unless payment exceeds {@code currentPayable}
     * @param currentPayable current payable owed to the supplier (&gt;= 0)
     * @return validated payment result
     */
    public static ValidatedPayment validate(
            SupplierPaymentMethod method,
            BigDecimal rawAmount,
            String rawReference,
            String note,
            Money currentPayable) {
        if (method == null) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED, 422, "Payment method is required.");
        }
        if (rawAmount == null || rawAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED, 422, "Payment amount must be greater than zero.");
        }
        Money amount = Money.of(rawAmount);
        if (amount.isZero() || amount.isNegative()) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED, 422, "Payment amount must be greater than zero.");
        }

        rejectCardNumberInText(rawReference);
        rejectCardNumberInText(note);

        String normalizedRef = normalizeReference(method, rawReference);

        Money payable = Objects.requireNonNullElse(currentPayable, Money.ZERO);
        boolean createsAdvance = amount.compareTo(payable) > 0;
        if (createsAdvance && (note == null || note.isBlank())) {
            throw new ProcurementRuleException(
                    ErrorCodes.PAYMENT_NOTE_REQUIRED,
                    422,
                    "A note is required when a payment exceeds the current payable and creates an advance.");
        }

        return new ValidatedPayment(method, amount, normalizedRef, createsAdvance);
    }

    /**
     * Validates a supplier ledger adjustment (debit or credit).
     *
     * @param direction {@link LedgerEntryType#ADJUSTMENT_DEBIT} or {@link
     *     LedgerEntryType#ADJUSTMENT_CREDIT}
     * @param rawAmount adjustment amount (&gt; 0)
     * @param note required explanatory note
     * @return validated positive {@link Money} amount
     */
    public static Money validateAdjustment(
            LedgerEntryType direction, BigDecimal rawAmount, String note) {
        if (direction != LedgerEntryType.ADJUSTMENT_DEBIT
                && direction != LedgerEntryType.ADJUSTMENT_CREDIT) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Adjustment direction must be ADJUSTMENT_DEBIT or ADJUSTMENT_CREDIT.");
        }
        if (rawAmount == null || rawAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Adjustment amount must be greater than zero.");
        }
        Money amount = Money.of(rawAmount);
        if (amount.isZero() || amount.isNegative()) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Adjustment amount must be greater than zero.");
        }
        if (note == null || note.isBlank()) {
            throw new ProcurementRuleException(
                    ErrorCodes.REASON_REQUIRED,
                    422,
                    "A note is required for a supplier ledger adjustment.");
        }
        rejectCardNumberInText(note);
        return amount;
    }

    /**
     * Rejects any card-number-like text in references, notes, or challan numbers using Phase 3's
     * PAN/Luhn detector.
     *
     * @param text free text or reference (nullable)
     */
    public static void rejectCardNumberInText(String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        if (PaymentRules.looksLikeCardNumber(text)) {
            throw new ProcurementRuleException(
                    ErrorCodes.CARD_NUMBER_REJECTED,
                    422,
                    "Full card numbers are never accepted in references or notes.");
        }
        Matcher matcher = DIGIT_RUN_PATTERN.matcher(text);
        while (matcher.find()) {
            if (PaymentRules.looksLikeCardNumber(matcher.group())) {
                throw new ProcurementRuleException(
                        ErrorCodes.CARD_NUMBER_REJECTED,
                        422,
                        "Full card numbers are never accepted in references or notes.");
            }
        }
    }

    private static String normalizeReference(SupplierPaymentMethod method, String rawReference) {
        if (rawReference == null || rawReference.isBlank()) {
            if (method.isReferenceRequired()) {
                throw new ProcurementRuleException(
                        ErrorCodes.PAYMENT_REFERENCE_REQUIRED,
                        422,
                        "A payment reference is required for " + method.name() + ".");
            }
            return null;
        }
        String normalized = rawReference.trim().toUpperCase(Locale.ROOT);
        if (!REFERENCE_PATTERN.matcher(normalized).matches()) {
            throw new ProcurementRuleException(
                    ErrorCodes.VALIDATION_FAILED,
                    422,
                    "Payment reference must be 4 to 30 letters, digits, or dashes.");
        }
        return normalized;
    }
}
