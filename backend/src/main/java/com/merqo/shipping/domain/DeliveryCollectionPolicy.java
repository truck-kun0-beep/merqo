package com.merqo.shipping.domain;

import com.merqo.common.money.Money;

/**
 * Decides how much cash the automatic COD collection on a delivery records.
 *
 * <p>Responsibility: compute the amount of the automatic collection and say whether the courier
 * reported something different from what the order expected.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>The amount to record is the amount the courier reported. When the courier reported nothing,
 *       the amount of the shipment is used.
 *   <li>The amount is capped at what is still expected and not collected yet, so a parcel can never
 *       collect more than the order owes.
 *   <li>An order without a cash on delivery collects nothing.
 *   <li>When the amount the courier reported differs from what the order still expected on this
 *       delivery, the difference is flagged, so staff can look at it.
 * </ul>
 *
 * <p>OOP concept: <b>Policy object</b> — the collection rule is unit tested on its own and the
 * delivery service never repeats it.
 */
public final class DeliveryCollectionPolicy {

    /** The flags the delivery can carry. */
    public enum Flag {
        /** The courier reported a different amount than the order expected. */
        COLLECTED_MISMATCH
    }

    /**
     * The result of the policy.
     *
     * @param amountToCollect the amount that is recorded, never more than what is still expected
     * @param flags the flags the delivery carries
     */
    public record CollectionDecision(Money amountToCollect, java.util.List<Flag> flags) {

        /**
         * Whether the delivery carries a flag.
         *
         * @param flag the flag to look for
         * @return {@code true} when the flag is present
         */
        public boolean hasFlag(Flag flag) {
            return flags.contains(flag);
        }
    }

    private DeliveryCollectionPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Computes the amount of the automatic COD collection.
     *
     * @param codExpected the cash the order expects
     * @param codAlreadyCollected the cash that was collected before
     * @param shipmentCodAmount the cash the shipment says the courier collects
     * @param reportedCollected the cash the courier reported, {@code null} when it reported nothing
     * @return the decision
     */
    public static CollectionDecision decide(
            Money codExpected,
            Money codAlreadyCollected,
            Money shipmentCodAmount,
            Money reportedCollected) {
        Money expected = codExpected == null ? Money.ZERO : codExpected;
        Money collected = codAlreadyCollected == null ? Money.ZERO : codAlreadyCollected;
        Money remaining = expected.minus(collected);
        if (remaining.compareTo(Money.ZERO) <= 0) {
            return new CollectionDecision(Money.ZERO, java.util.List.of());
        }

        Money shipmentAmount = shipmentCodAmount == null ? Money.ZERO : shipmentCodAmount;
        Money source = reportedCollected == null ? shipmentAmount : reportedCollected;
        if (source.compareTo(Money.ZERO) <= 0) {
            return new CollectionDecision(Money.ZERO, java.util.List.of());
        }

        Money capped = source.min(remaining);
        boolean mismatch = source.compareTo(remaining) != 0;
        return new CollectionDecision(
                capped,
                mismatch ? java.util.List.of(Flag.COLLECTED_MISMATCH) : java.util.List.of());
    }
}
