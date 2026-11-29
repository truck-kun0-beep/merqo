package com.merqo.shipping.domain;

import java.math.BigDecimal;

/**
 * The request that is sent to a courier to book one parcel.
 *
 * <p>Responsibility: carry every value a courier may need, in the words of Merqo. The adapter
 * translates it into the JSON body of the courier.
 *
 * <p>The COD amount is never taken from the browser. The server computes it and puts it here, so a
 * tampered request cannot change the cash the courier collects.
 *
 * <p>OOP concept: <b>Immutable value object</b> — the request never changes while it travels to the
 * courier.
 *
 * @param courier the courier the parcel is booked with
 * @param merchantRef the reference the courier sees, which is the order number
 * @param recipientName the name of the recipient
 * @param recipientPhone the normalized phone number of the recipient
 * @param recipientAddress the address of the recipient
 * @param cityId the courier city identifier, {@code null} when the courier has no directory
 * @param zoneId the courier zone identifier, {@code null} when the courier has no directory
 * @param areaId the courier area identifier, {@code null} when the courier has no directory
 * @param itemSummary the summary of the goods
 * @param weightKg the weight of the parcel in kilogram
 * @param codAmount the cash the courier collects
 * @param note the note for the rider, may be {@code null}
 */
public record BookingRequest(
        Courier courier,
        String merchantRef,
        String recipientName,
        String recipientPhone,
        String recipientAddress,
        String cityId,
        String zoneId,
        String areaId,
        String itemSummary,
        BigDecimal weightKg,
        BigDecimal codAmount,
        String note) {

    /**
     * Whether the request carries the location identifiers the courier needs.
     *
     * @return {@code true} when the city and the zone are known
     */
    public boolean hasLocationIds() {
        return cityId != null && !cityId.isBlank() && zoneId != null && !zoneId.isBlank();
    }
}
