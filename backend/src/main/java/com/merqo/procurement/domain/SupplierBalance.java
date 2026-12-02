package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import com.merqo.common.money.Money;

/**
 * Pure Java derived supplier balance calculator.
 *
 * <p>Responsibility: sum signed supplier ledger entries where positive means the business owes the
 * supplier ({@link #payable()}) and negative means the supplier holds an advance ({@link
 * #advance()}). Balances are never stored in the database.
 *
 * <p>OOP concept: <b>Value Object &amp; Static Factory</b> — immutable balance snapshot derived
 * purely from ledger entries.
 *
 * @param netBalance signed balance (positive = payable owed, negative = advance held by supplier)
 */
public record SupplierBalance(Money netBalance) {

    /**
     * One ledger entry input for balance calculation.
     *
     * @param type entry type
     * @param amount positive stored amount
     */
    public record Entry(LedgerEntryType type, BigDecimal amount) {}

    /**
     * Computes the derived balance from an ordered or unordered list of ledger entries.
     *
     * @param entries supplier ledger entries
     * @return derived {@link SupplierBalance}
     */
    public static SupplierBalance fromEntries(List<Entry> entries) {
        Objects.requireNonNull(entries, "Entries must not be null.");
        Money net = Money.ZERO;
        for (Entry entry : entries) {
            Objects.requireNonNull(entry, "Entry must not be null.");
            Objects.requireNonNull(entry.type(), "Entry type must not be null.");
            Money positive = Money.of(entry.amount());
            if (positive.isNegative() || positive.isZero()) {
                throw new IllegalArgumentException("Ledger entry amount must be positive.");
            }
            net = net.plus(entry.type().signedAmount(positive));
        }
        return new SupplierBalance(net);
    }

    /**
     * Positive amount owed to the supplier, or {@link Money#ZERO} when settled or in advance.
     *
     * @return payable amount (&gt;= 0)
     */
    public Money payable() {
        return netBalance.isNegative() ? Money.ZERO : netBalance;
    }

    /**
     * Positive advance held by the supplier, or {@link Money#ZERO} when zero or payable.
     *
     * @return advance amount (&gt;= 0)
     */
    public Money advance() {
        return netBalance.isNegative() ? netBalance.absolute() : Money.ZERO;
    }

    /**
     * Whether the supplier balance is exactly zero.
     *
     * @return {@code true} when {@code netBalance == 0}
     */
    public boolean isZero() {
        return netBalance.isZero();
    }
}
