package com.merqo.pos.domain;

import java.math.BigDecimal;
import java.util.List;

import com.merqo.common.money.LargestRemainder;
import com.merqo.common.money.Money;

/**
 * Allocates a whole-bill discount proportionally across sale lines without rounding drift.
 *
 * <p>Responsibility: validate whole-bill discount constraints and delegate exact largest-remainder
 * splitting to {@link LargestRemainder} so allocated parts always sum exactly to the whole
 * discount.
 *
 * <p>OOP concept: <b>Single Responsibility &amp; Delegation</b> — isolates POS discount validation
 * while reusing shared largest-remainder arithmetic.
 */
public final class DiscountAllocator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private DiscountAllocator() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Proportionally allocates {@code totalDiscount} over {@code lineWeights}.
     *
     * @param totalDiscount whole-bill discount to allocate (never negative)
     * @param lineWeights pre-bill-discount subtotals of each line (never negative)
     * @return list of allocated discounts matching {@code lineWeights.size()}, summing exactly to
     *     {@code totalDiscount}
     */
    public static List<Money> allocate(Money totalDiscount, List<Money> lineWeights) {
        if (totalDiscount == null || totalDiscount.isNegative()) {
            throw new IllegalArgumentException("Total discount must not be null or negative.");
        }
        if (lineWeights == null || lineWeights.isEmpty()) {
            if (!totalDiscount.isZero()) {
                throw new IllegalArgumentException(
                        "Cannot allocate a non-zero discount across zero lines.");
            }
            return List.of();
        }

        long totalWeight = 0;
        for (Money w : lineWeights) {
            if (w == null || w.isNegative()) {
                throw new IllegalArgumentException("Line weight must not be null or negative.");
            }
            totalWeight += w.amount().multiply(HUNDRED).longValueExact();
        }
        long discountCents = totalDiscount.amount().multiply(HUNDRED).longValueExact();
        if (discountCents > totalWeight) {
            throw new IllegalArgumentException("Discount exceeds total eligible line subtotals.");
        }
        return LargestRemainder.allocate(totalDiscount, lineWeights);
    }
}
