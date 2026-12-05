package com.merqo.finance.domain;

import java.util.Comparator;
import java.util.List;

import com.merqo.common.money.Money;

/**
 * Pure resolution rule deciding the effective cost amount of one cell for one month.
 *
 * <p>Responsibility: evaluate monthly entry overrides against forward-only effective-dated
 * schedules, tie-breaking concurrent writes deterministically by identity {@code seq}.
 *
 * <p>Rule:
 *
 * <ol>
 *   <li>If one or more entry versions exist for the target month, the entry with the highest {@code
 *       seq} wins ({@code source = ENTRY, unconfirmed = false}).
 *   <li>Otherwise, among schedule versions whose {@code effectiveMonth <= targetMonth}, the latest
 *       effective month (then highest {@code seq}) wins ({@code source = SCHEDULE, unconfirmed =
 *       true}). A schedule amount of {@code 0} ends a cost.
 *   <li>Otherwise, effective amount is zero ({@code source = NONE, unconfirmed = false}).
 * </ol>
 *
 * <p>OOP concept: <b>Pure Function &amp; Value Projection</b> — deterministic resolution
 * independent of database or service state.
 */
public final class EffectiveCostResolver {

    private EffectiveCostResolver() {
        // Utility class: not meant to be instantiated.
    }

    /** Origin of a resolved monthly cost figure. */
    public enum CostSource {
        ENTRY,
        SCHEDULE,
        NONE
    }

    /**
     * Resolved cost value for one cell and month.
     *
     * @param amount effective monthly cost
     * @param source whether confirmed via monthly entry, carried from schedule, or unset
     * @param unconfirmed {@code true} when derived from a schedule without a monthly entry
     */
    public record EffectiveCost(Money amount, CostSource source, boolean unconfirmed) {}

    /**
     * Minimal representation of an append-only monthly cost entry version.
     *
     * @param month target month
     * @param amount entry amount
     * @param seq monotonic identity sequence
     */
    public record EntryVersion(CostMonth month, Money amount, long seq) {}

    /**
     * Minimal representation of an append-only effective-dated cost schedule version.
     *
     * @param effectiveMonth first month from which this amount applies
     * @param amount scheduled monthly amount (0 ends the cost)
     * @param seq monotonic identity sequence
     */
    public record ScheduleVersion(CostMonth effectiveMonth, Money amount, long seq) {}

    /**
     * Resolves the effective cost of one cell for {@code targetMonth}.
     *
     * @param targetMonth month being evaluated
     * @param entries entry versions for this cell (may be empty)
     * @param schedules schedule versions for this cell (may be empty)
     * @return resolved {@link EffectiveCost}
     */
    public static EffectiveCost resolve(
            CostMonth targetMonth, List<EntryVersion> entries, List<ScheduleVersion> schedules) {
        if (targetMonth == null) {
            throw new IllegalArgumentException("targetMonth must not be null.");
        }
        if (entries != null) {
            var latestEntry =
                    entries.stream()
                            .filter(e -> e.month().equals(targetMonth))
                            .max(Comparator.comparingLong(EntryVersion::seq));
            if (latestEntry.isPresent()) {
                return new EffectiveCost(latestEntry.get().amount(), CostSource.ENTRY, false);
            }
        }
        if (schedules != null) {
            var latestSchedule =
                    schedules.stream()
                            .filter(s -> !s.effectiveMonth().isAfter(targetMonth))
                            .max(
                                    Comparator.comparing(ScheduleVersion::effectiveMonth)
                                            .thenComparingLong(ScheduleVersion::seq));
            if (latestSchedule.isPresent()) {
                return new EffectiveCost(latestSchedule.get().amount(), CostSource.SCHEDULE, true);
            }
        }
        return new EffectiveCost(Money.ZERO, CostSource.NONE, false);
    }
}
