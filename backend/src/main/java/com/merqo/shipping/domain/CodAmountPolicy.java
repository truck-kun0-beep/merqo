package com.merqo.shipping.domain;

import com.merqo.common.money.Money;

/**
 * Decides how much cash the courier collects on delivery.
 *
 * <p>Responsibility: compute the cash to collect from the derived payment position of the order and
 * say whether the amount has a fraction that the courier cannot be given exactly.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>The amount to collect is the cash the order still owes, which is {@code codUncollected} of
 *       the {@link com.merqo.payments.domain.OrderPaymentPosition}.
 *   <li>A prepaid order collects nothing, so the amount is zero.
 *   <li>The amount a client sends is never used. The server always computes the amount itself.
 * </ul>
 *
 * <p>The fraction flag exists because the courier APIs take a whole number of taka, while Merqo
 * keeps money with two decimals. When the amount has a fraction, Merqo sends the whole part and
 * records the difference in the shipment, so nothing is lost silently.
 *
 * <p>OOP concept: <b>Policy object</b> — the rule lives in one class and is unit tested without a
 * database.
 */
public final class CodAmountPolicy {

    private CodAmountPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Computes the cash to collect on delivery.
     *
     * @param codUncollected the cash the order still owes
     * @return the computed amount
     */
    public static Money amountToCollect(Money codUncollected) {
        return codUncollected == null ? Money.ZERO : codUncollected;
    }

    /**
     * Whether the amount has a fraction that a courier cannot be given exactly.
     *
     * @param amount the amount to check
     * @return {@code true} when the amount is not a whole number of taka
     */
    public static boolean isFractional(Money amount) {
        if (amount == null) {
            return false;
        }
        return amount.amount().stripTrailingZeros().scale() > 0;
    }

    /**
     * The whole part of the amount, which is what a courier accepts.
     *
     * @param amount the amount to round
     * @return the amount without its fraction
     */
    public static Money wholePart(Money amount) {
        if (amount == null) {
            return Money.ZERO;
        }
        return Money.of(amount.amount().setScale(0, java.math.RoundingMode.DOWN));
    }
}
