package com.merqo.shipping.domain;

import com.merqo.common.money.Money;

/**
 * The rules of the automatic cash collection on a delivery.
 *
 * <p>Responsibility: name the outcome of the delivery collection so the shipping service and the
 * exceptions screen agree on the same words.
 *
 * <p>OOP concept: <b>Named constants</b> — a closed set, so a typo is a compile error.
 */
public final class ShipmentFlags {

    /** The courier reported a different amount than the order expected. */
    public static final String COLLECTED_MISMATCH = "COLLECTED_MISMATCH";

    /** The delivery was partial and staff still have to resolve it. */
    public static final String PARTIAL_DELIVERY = "PARTIAL_DELIVERY";

    /** The courier reported a status Merqo does not know. */
    public static final String UNKNOWN_STATUS = "UNKNOWN_STATUS";

    /** The shipment has been silent for too long. */
    public static final String STALE = "STALE";

    /** The parcel is on its way back and the goods are still expected. */
    public static final String AWAITING_RETURN = "AWAITING_RETURN";

    private ShipmentFlags() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether the amount the courier collected differs from what the order expected.
     *
     * @param expected the cash the order expects
     * @param collected the cash the courier collected
     * @return {@code true} when the two differ
     */
    public static boolean isCollectedMismatch(Money expected, Money collected) {
        if (expected == null || collected == null) {
            return false;
        }
        return expected.compareTo(collected) != 0;
    }
}
