package com.merqo.shipping.domain;

import java.util.Locale;

/**
 * The courier partners Merqo ships with.
 *
 * <p>Responsibility: name every courier once, tell how it is shown to staff, and tell whether the
 * courier needs city, zone and area identifiers before a parcel may be booked.
 *
 * <p>The strings {@code PATHAO} and {@code STEADFAST} are the ones already stored in {@code
 * cod_collections}, so the same courier is written the same way everywhere.
 *
 * <p>OOP concept: <b>Enums with behaviour</b> — the display name and the location requirement
 * travel on the constant instead of being repeated in every caller.
 */
public enum Courier {
    /** Pathao Courier. Needs city, zone and area identifiers. */
    PATHAO("Pathao", true, 100),

    /** Steadfast Courier. Takes the plain address and has no location directory. */
    STEADFAST("Steadfast", false, 120);

    /** The longest item summary Merqo sends to a courier of this kind. */
    private final int maxItemSummaryLength;

    private final String displayName;
    private final boolean needsLocationIds;

    Courier(String displayName, boolean needsLocationIds, int maxItemSummaryLength) {
        this.displayName = displayName;
        this.needsLocationIds = needsLocationIds;
        this.maxItemSummaryLength = maxItemSummaryLength;
    }

    /**
     * The name shown to staff.
     *
     * @return the display name
     */
    public String getDisplayName() {
        return displayName;
    }

    /**
     * Whether a booking to this courier needs the city, zone and area identifiers.
     *
     * @return {@code true} when the courier has a location directory
     */
    public boolean needsLocationIds() {
        return needsLocationIds;
    }

    /**
     * The longest item summary this courier accepts.
     *
     * <p>The courier documentation does not state a hard limit for the item description, so Merqo
     * keeps its own documented cap and truncates the summary to it.
     *
     * @return the maximum number of characters
     */
    public int getMaxItemSummaryLength() {
        return maxItemSummaryLength;
    }

    /**
     * Parses a courier name case-insensitively.
     *
     * @param raw courier code
     * @return the courier
     * @throws ShippingRuleException when the courier is unknown
     */
    public static Courier fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ShippingRuleException("VALIDATION_FAILED", 422, "A courier is required.");
        }
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new ShippingRuleException(
                    "VALIDATION_FAILED", 422, "Unsupported courier: " + raw);
        }
    }
}
