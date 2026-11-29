package com.merqo.shipping.domain;

/**
 * Translates the status string of one courier into the internal shipment status.
 *
 * <p>Responsibility: hold the status table of one courier and never fail. A raw string that Merqo
 * does not know becomes {@link ShipmentStatus#UNKNOWN}, so a courier that renames a status never
 * breaks the tracking loop.
 *
 * <p>OOP concept: <b>Interface / Strategy</b> — every courier brings its own table, and the
 * tracking code never knows which courier it is talking to.
 */
public interface CourierStatusMapper {

    /**
     * The courier this table belongs to.
     *
     * @return the courier
     */
    Courier courier();

    /**
     * Translates a raw courier status.
     *
     * @param rawStatus the status exactly as the courier wrote it
     * @return the internal status, never {@code null}
     */
    ShipmentStatus map(String rawStatus);

    /**
     * Normalizes a raw status so the lookup does not depend on the spelling of the courier.
     *
     * <p>The text is lower-cased, trimmed, and every run of punctuation or whitespace becomes a
     * single space. {@code "Out for Delivery"}, {@code "out_for_delivery"} and {@code "OUT FOR
     * DELIVERY"} therefore all become the same key.
     *
     * @param rawStatus the raw status
     * @return the normalized key
     */
    default String normalize(String rawStatus) {
        if (rawStatus == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(rawStatus.length());
        boolean lastWasSpace = true;
        for (char character : rawStatus.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(character)) {
                builder.append(character);
                lastWasSpace = false;
            } else if (!lastWasSpace) {
                builder.append(' ');
                lastWasSpace = true;
            }
        }
        return builder.toString().trim();
    }
}
