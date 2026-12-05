package com.merqo.common.money;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Shared exact monetary allocation using the largest-remainder (Hamilton) method in minor units.
 *
 * <p>Responsibility: split a {@link Money} total proportionally across non-negative weights so the
 * resulting parts always sum exactly to the total with zero rounding drift.
 *
 * <p>OOP concept: <b>Reuse &amp; Pure Function</b> — unifies exact-split rounding for both
 * whole-bill/order discounts and shared central-cost allocation without duplicating remainder
 * logic.
 */
public final class LargestRemainder {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private LargestRemainder() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Proportionally allocates {@code total} across {@link Money} weights, breaking remainder ties
     * by larger weight first and then earlier index.
     *
     * @param total total amount to distribute (must not be null or negative)
     * @param weights non-negative weight amounts (must sum to &gt; 0 when {@code total} &gt; 0)
     * @return list of allocated amounts whose sum equals {@code total}
     */
    public static List<Money> allocate(Money total, List<Money> weights) {
        if (weights == null) {
            throw new IllegalArgumentException("Weights must not be null.");
        }
        List<BigDecimal> decimalWeights = new ArrayList<>(weights.size());
        for (Money w : weights) {
            if (w == null || w.isNegative()) {
                throw new IllegalArgumentException("Weight must not be null or negative.");
            }
            decimalWeights.add(w.amount().multiply(HUNDRED));
        }
        return allocateByWeights(
                total,
                decimalWeights,
                (a, b) -> {
                    int byWeight = decimalWeights.get(b).compareTo(decimalWeights.get(a));
                    return byWeight != 0 ? byWeight : Integer.compare(a, b);
                });
    }

    /**
     * Proportionally allocates {@code total} across non-negative {@link BigDecimal} weights with an
     * explicit deterministic tie-breaker.
     *
     * <p>The {@code total} may be positive, zero, or negative; minor units of {@code total} are
     * split proportionally using exact {@link BigInteger} arithmetic so arbitrary multi-billion
     * weights never overflow.
     *
     * @param total total amount to distribute (never {@code null})
     * @param weights non-negative weight values (never {@code null})
     * @param tieBreaker comparator over zero-based item indices used when fractional remainders tie
     *     (nullable: falls back to index order)
     * @return list of allocated amounts matching {@code weights.size()} whose sum equals {@code
     *     total}
     */
    public static List<Money> allocateByWeights(
            Money total, List<BigDecimal> weights, Comparator<Integer> tieBreaker) {
        if (total == null) {
            throw new IllegalArgumentException("Total amount must not be null.");
        }
        if (weights == null) {
            throw new IllegalArgumentException("Weights must not be null.");
        }
        if (weights.isEmpty()) {
            if (!total.isZero()) {
                throw new IllegalArgumentException(
                        "Cannot allocate a non-zero amount across zero targets.");
            }
            return List.of();
        }

        if (total.isNegative()) {
            List<Money> positiveSplit = allocateByWeights(total.negated(), weights, tieBreaker);
            List<Money> negated = new ArrayList<>(positiveSplit.size());
            for (Money part : positiveSplit) {
                negated.add(part.negated());
            }
            return negated;
        }

        int n = weights.size();
        long totalCents = total.amount().multiply(HUNDRED).longValueExact();
        if (totalCents == 0) {
            List<Money> zeros = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                zeros.add(Money.ZERO);
            }
            return zeros;
        }

        int maxScale = 0;
        for (BigDecimal w : weights) {
            if (w == null || w.signum() < 0) {
                throw new IllegalArgumentException("Weight must not be null or negative.");
            }
            if (w.scale() > maxScale) {
                maxScale = w.scale();
            }
        }

        BigInteger[] scaledWeights = new BigInteger[n];
        BigInteger totalWeight = BigInteger.ZERO;
        for (int i = 0; i < n; i++) {
            BigInteger scaled = weights.get(i).movePointRight(maxScale).toBigIntegerExact();
            scaledWeights[i] = scaled;
            totalWeight = totalWeight.add(scaled);
        }

        if (totalWeight.signum() <= 0) {
            throw new IllegalArgumentException(
                    "Total weight must be positive when total amount is non-zero.");
        }

        BigInteger totalCentsBig = BigInteger.valueOf(totalCents);
        long[] shares = new long[n];
        BigInteger[] remainders = new BigInteger[n];
        long allocatedSum = 0L;

        for (int i = 0; i < n; i++) {
            BigInteger numerator = totalCentsBig.multiply(scaledWeights[i]);
            BigInteger[] divRem = numerator.divideAndRemainder(totalWeight);
            shares[i] = divRem[0].longValueExact();
            remainders[i] = divRem[1];
            allocatedSum += shares[i];
        }

        long leftover = totalCents - allocatedSum;
        if (leftover > 0) {
            List<Integer> eligible = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                if (scaledWeights[i].signum() > 0) {
                    eligible.add(i);
                }
            }
            Comparator<Integer> secondary = tieBreaker != null ? tieBreaker : Integer::compare;
            eligible.sort(
                    (a, b) -> {
                        int cmp = remainders[b].compareTo(remainders[a]);
                        if (cmp != 0) {
                            return cmp;
                        }
                        int tied = secondary.compare(a, b);
                        return tied != 0 ? tied : Integer.compare(a, b);
                    });
            for (int k = 0; k < leftover; k++) {
                shares[eligible.get(k)] += 1L;
            }
        }

        List<Money> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            result.add(Money.of(BigDecimal.valueOf(shares[i], Money.SCALE)));
        }
        return result;
    }
}
