package com.merqo.procurement.domain;

import java.util.Objects;

import com.merqo.common.money.Money;

/**
 * Types of append-only supplier ledger entries.
 *
 * <p>Responsibility: classify every ledger entry and encode its arithmetic sign ({@code +1}
 * increases payable owed to the supplier, {@code -1} reduces payable or increases supplier
 * advance). Stored ledger amounts are always positive.
 *
 * <p>OOP concept: <b>Enum with Behaviour &amp; Encapsulation</b> — each constant carries its own
 * sign and classification predicates.
 */
public enum LedgerEntryType {
    PURCHASE(1, true),
    PAYMENT(-1, false),
    ADJUSTMENT_DEBIT(1, true),
    ADJUSTMENT_CREDIT(-1, false),
    OPENING_PAYABLE(1, true),
    OPENING_ADVANCE(-1, false);

    private final int sign;
    private final boolean bill;

    LedgerEntryType(int sign, boolean bill) {
        this.sign = sign;
        this.bill = bill;
    }

    /**
     * Sign of this entry type ({@code +1} for payable increases, {@code -1} for credits/payments).
     *
     * @return {@code 1} or {@code -1}
     */
    public int getSign() {
        return sign;
    }

    /**
     * Whether this entry type creates a payable bill aged against supplier payment terms.
     *
     * @return {@code true} for {@code PURCHASE}, {@code ADJUSTMENT_DEBIT}, and {@code
     *     OPENING_PAYABLE}
     */
    public boolean isBill() {
        return bill;
    }

    /**
     * Whether this entry type is a credit reducing payable ({@code PAYMENT}, {@code
     * ADJUSTMENT_CREDIT}, {@code OPENING_ADVANCE}).
     *
     * @return {@code true} when sign is {@code -1}
     */
    public boolean isCredit() {
        return sign < 0;
    }

    /**
     * Applies this entry's sign to a positive {@link Money} amount.
     *
     * @param positiveAmount positive stored entry amount
     * @return signed {@link Money} contribution
     */
    public Money signedAmount(Money positiveAmount) {
        Objects.requireNonNull(positiveAmount, "Amount must not be null");
        if (positiveAmount.isNegative()) {
            throw new IllegalArgumentException("Ledger entry amount must not be negative.");
        }
        return sign > 0 ? positiveAmount : positiveAmount.negated();
    }
}
