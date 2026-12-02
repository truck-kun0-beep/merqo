package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

import com.merqo.common.money.Money;

/**
 * Pure Java valuation helper for goods receipts.
 *
 * <p>Responsibility: compute each receipt line's monetary value ({@code Money(unitCost) *
 * quantity}) and sum line values into the receipt total using Merqo's shared {@link Money} rounding
 * rule, never computing in {@code double}.
 *
 * <p>OOP concept: <b>Single Responsibility &amp; Value Object Composition</b> — delegates all
 * rounding and arithmetic to {@link Money}.
 */
public final class ReceiptValuation {

    private ReceiptValuation() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Line item input for valuation.
     *
     * @param quantity whole quantity (&gt; 0)
     * @param unitCost unit cost
     */
    public record LineCost(int quantity, BigDecimal unitCost) {}

    /**
     * Computes the value of a single receipt line using {@link Money#of(BigDecimal)} and {@link
     * Money#multipliedBy(BigDecimal)}.
     *
     * @param quantity whole quantity (&gt; 0)
     * @param unitCost unit cost
     * @return rounded {@link Money} line value
     */
    public static Money lineValue(int quantity, BigDecimal unitCost) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Quantity must be positive.");
        }
        Objects.requireNonNull(unitCost, "Unit cost must not be null.");
        if (unitCost.signum() < 0) {
            throw new IllegalArgumentException("Unit cost must not be negative.");
        }
        return Money.of(unitCost).multipliedBy(BigDecimal.valueOf(quantity));
    }

    /**
     * Computes the total value of all receipt lines.
     *
     * @param lines receipt line costs
     * @return sum of rounded line values
     */
    public static Money totalValue(List<LineCost> lines) {
        Objects.requireNonNull(lines, "Lines must not be null.");
        Money total = Money.ZERO;
        for (LineCost line : lines) {
            total = total.plus(lineValue(line.quantity(), line.unitCost()));
        }
        return total;
    }
}
