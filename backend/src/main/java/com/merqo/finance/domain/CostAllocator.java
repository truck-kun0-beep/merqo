package com.merqo.finance.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.LargestRemainder;
import com.merqo.common.money.Money;

/**
 * Allocates central shared costs across active branches and the online fulfillment warehouse.
 *
 * <p>Responsibility: validate {@link AllocationMethod#CUSTOM_PERCENT} rules (exact 100% sum across
 * valid locations) and split central amounts deterministically using {@link LargestRemainder} with
 * location-id tie-breaking so parts always sum exactly to the central amount.
 *
 * <p>OOP concept: <b>Strategy Selection &amp; Delegation</b> — selects weight vectors per {@link
 * AllocationMethod} and delegates exact remainder distribution to {@link LargestRemainder}.
 */
public final class CostAllocator {

    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    private CostAllocator() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Target location candidate with optional sales figure for {@link AllocationMethod#BY_SALES}.
     *
     * @param locationId active branch or online fulfillment warehouse id
     * @param netSalesInPeriod location net sales during the overlapping month range (nullable -> 0)
     */
    public record AllocationTarget(UUID locationId, Money netSalesInPeriod) {}

    /**
     * Custom percentage share input for {@link AllocationMethod#CUSTOM_PERCENT}.
     *
     * @param locationId target location id
     * @param percent percentage between 0 and 100 (scale <= 2)
     */
    public record CustomShare(UUID locationId, BigDecimal percent) {}

    /**
     * Validates a proposed allocation rule before writing an append-only rule version.
     *
     * @param method chosen allocation method
     * @param shares custom share entries (required only for {@code CUSTOM_PERCENT})
     * @param validLocationIds active branch + online-warehouse location ids
     */
    public static void validateRule(
            AllocationMethod method, List<CustomShare> shares, Set<UUID> validLocationIds) {
        if (method == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.ALLOCATION_INVALID, "Allocation method is required.");
        }
        if (method != AllocationMethod.CUSTOM_PERCENT) {
            return;
        }
        if (shares == null || shares.isEmpty()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.ALLOCATION_INVALID,
                    "Custom allocation shares are required for CUSTOM_PERCENT.");
        }
        Set<UUID> seen = new LinkedHashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (CustomShare share : shares) {
            if (share == null || share.locationId() == null || share.percent() == null) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "Every allocation share requires a locationId and percent.");
            }
            if (!seen.add(share.locationId())) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "Duplicate location in allocation shares: " + share.locationId());
            }
            if (validLocationIds != null && !validLocationIds.contains(share.locationId())) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "Allocation share target must be an active branch or online warehouse: "
                                + share.locationId());
            }
            if (share.percent().signum() < 0 || share.percent().scale() > 2) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "Allocation share percent must be >= 0 with at most 2 decimal places.");
            }
            total = total.add(share.percent());
        }
        if (total.compareTo(ONE_HUNDRED) != 0) {
            throw FinanceRuleException.validation(
                    ErrorCodes.ALLOCATION_INVALID,
                    "Custom allocation shares must sum to exactly 100.00% (was "
                            + total.toPlainString()
                            + "%).");
        }
    }

    /**
     * Allocates {@code centralAmount} over {@code targets} according to {@code method}.
     *
     * <p>Targets are sorted deterministically by {@code locationId.toString()} before invoking
     * {@link LargestRemainder#allocateByWeights} so tie-breaks on equal remainders are completely
     * reproducible. When {@code method == BY_SALES} and total positive sales across targets is
     * zero, allocation automatically falls back to {@link AllocationMethod#EQUAL}.
     *
     * @param centralAmount central cost to allocate (never {@code null})
     * @param method active allocation method
     * @param targets eligible target locations
     * @param customSharesByLocation percent shares (used when {@code method == CUSTOM_PERCENT})
     * @return deterministic ordered map from location id to allocated {@link Money} summing exactly
     *     to {@code centralAmount}
     */
    public static Map<UUID, Money> allocate(
            Money centralAmount,
            AllocationMethod method,
            List<AllocationTarget> targets,
            Map<UUID, BigDecimal> customSharesByLocation) {
        if (centralAmount == null || centralAmount.isNegative()) {
            throw new IllegalArgumentException("centralAmount must not be null or negative.");
        }
        if (method == null) {
            throw new IllegalArgumentException("method must not be null.");
        }
        if (targets == null || targets.isEmpty()) {
            if (!centralAmount.isZero()) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "No active branch or online warehouse exists to receive central cost allocation.");
            }
            return Map.of();
        }

        List<AllocationTarget> sortedTargets =
                targets.stream()
                        .sorted(Comparator.comparing(t -> t.locationId().toString()))
                        .toList();

        List<BigDecimal> weights = new ArrayList<>(sortedTargets.size());
        if (method == AllocationMethod.EQUAL) {
            for (int i = 0; i < sortedTargets.size(); i++) {
                weights.add(BigDecimal.ONE);
            }
        } else if (method == AllocationMethod.BY_SALES) {
            BigDecimal positiveSum = BigDecimal.ZERO;
            List<BigDecimal> candidate = new ArrayList<>(sortedTargets.size());
            for (AllocationTarget target : sortedTargets) {
                Money sales = target.netSalesInPeriod();
                BigDecimal w =
                        sales != null && sales.amount().signum() > 0
                                ? sales.amount()
                                : BigDecimal.ZERO;
                candidate.add(w);
                positiveSum = positiveSum.add(w);
            }
            if (positiveSum.signum() == 0) {
                for (int i = 0; i < sortedTargets.size(); i++) {
                    weights.add(BigDecimal.ONE);
                }
            } else {
                weights.addAll(candidate);
            }
        } else {
            BigDecimal customTotal = BigDecimal.ZERO;
            for (AllocationTarget target : sortedTargets) {
                BigDecimal pct =
                        customSharesByLocation == null
                                ? BigDecimal.ZERO
                                : customSharesByLocation.getOrDefault(
                                        target.locationId(), BigDecimal.ZERO);
                if (pct.signum() < 0 || pct.scale() > 2) {
                    throw FinanceRuleException.validation(
                            ErrorCodes.ALLOCATION_INVALID,
                            "Custom allocation percent must be >= 0 with <= 2 decimals.");
                }
                weights.add(pct);
                customTotal = customTotal.add(pct);
            }
            if (customTotal.compareTo(ONE_HUNDRED) != 0) {
                throw FinanceRuleException.validation(
                        ErrorCodes.ALLOCATION_INVALID,
                        "Custom allocation shares for targets must sum to 100.00% (was "
                                + customTotal.toPlainString()
                                + "%).");
            }
        }

        List<Money> allocated =
                LargestRemainder.allocateByWeights(centralAmount, weights, Integer::compare);
        Map<UUID, Money> result = new LinkedHashMap<>();
        for (int i = 0; i < sortedTargets.size(); i++) {
            result.put(sortedTargets.get(i).locationId(), allocated.get(i));
        }
        return result;
    }
}
