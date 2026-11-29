package com.merqo.shipping.domain;

import java.util.ArrayList;
import java.util.List;

import com.merqo.common.money.Money;
import com.merqo.orders.domain.PhoneNumber;

/**
 * Builds the booking form of an order, already filled in.
 *
 * <p>Responsibility: turn an order into the values the staff see on the booking form, and name the
 * things that still need attention before the parcel may be booked.
 *
 * <p>The item summary reads like {@code 2 x Black Tee (M), 1 x Blue Tee (L)}. When it is longer
 * than the courier accepts, it is cut and an ellipsis is added, so the courier always receives a
 * valid length.
 *
 * <p>The warnings are the three things that stop a booking:
 *
 * <ul>
 *   <li>{@link Warning#INVALID_PHONE} — the rider cannot call the customer.
 *   <li>{@link Warning#PAYMENT_NOT_READY} — the money of the order is not settled.
 *   <li>{@link Warning#UNMATCHED_LOCATION} — the address did not match a courier location.
 * </ul>
 *
 * <p>OOP concept: <b>Factory of an immutable value object</b> — the builder never touches the
 * database, so the prefill can be unit tested on its own.
 */
public final class BookingPrefillBuilder {

    /** Something on the booking form that still needs the attention of the staff. */
    public enum Warning {
        /** The phone number of the order is not a valid mobile number. */
        INVALID_PHONE,
        /** The payment of the order is not settled yet. */
        PAYMENT_NOT_READY,
        /** The address did not match a courier location, so the staff must pick one. */
        UNMATCHED_LOCATION
    }

    /**
     * One line of the order, as it is shown in the item summary.
     *
     * @param name the product name with its variant
     * @param quantity how many pieces of it
     */
    public record PrefillLine(String name, int quantity) {}

    /**
     * The filled in booking form.
     *
     * @param recipientName the name of the recipient
     * @param recipientPhone the normalized phone number, empty when it is not valid
     * @param recipientAddress the address of the recipient
     * @param itemSummary the summary of the goods, shortened to the courier limit
     * @param weightKg the weight of the parcel in kilogram
     * @param codAmount the cash the courier collects
     * @param merchantRef the reference the courier sees, which is the order number
     * @param note the note for the rider, may be {@code null}
     * @param warnings the things that still need the attention of the staff
     */
    public record BookingPrefill(
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String itemSummary,
            double weightKg,
            Money codAmount,
            String merchantRef,
            String note,
            List<Warning> warnings) {}

    private BookingPrefillBuilder() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Builds the booking form of an order.
     *
     * @param courier the courier the parcel is booked with
     * @param recipientName the name of the recipient
     * @param rawPhone the phone number as it was captured
     * @param recipientAddress the address of the recipient
     * @param lines the lines of the order
     * @param weightKg the weight of the parcel in kilogram
     * @param codAmount the cash the courier collects
     * @param paymentReady whether the payment of the order is settled
     * @param locationMatched whether the address matched a courier location
     * @param merchantRef the reference the courier sees, which is the order number
     * @param note the note for the rider, may be {@code null}
     * @return the filled in booking form
     */
    public static BookingPrefill build(
            Courier courier,
            String recipientName,
            String rawPhone,
            String recipientAddress,
            List<PrefillLine> lines,
            double weightKg,
            Money codAmount,
            boolean paymentReady,
            boolean locationMatched,
            String merchantRef,
            String note) {
        PhoneNumber phone = PhoneNumber.parse(rawPhone);
        List<Warning> warnings = new ArrayList<>();
        if (!phone.isValid()) {
            warnings.add(Warning.INVALID_PHONE);
        }
        if (!paymentReady) {
            warnings.add(Warning.PAYMENT_NOT_READY);
        }
        if (courier.needsLocationIds() && !locationMatched) {
            warnings.add(Warning.UNMATCHED_LOCATION);
        }

        return new BookingPrefill(
                recipientName == null ? "" : recipientName.trim(),
                phone.normalized() == null ? "" : phone.normalized(),
                recipientAddress == null ? "" : recipientAddress.trim(),
                itemSummary(lines, courier),
                weightKg,
                codAmount == null ? Money.ZERO : codAmount,
                merchantRef,
                note,
                List.copyOf(warnings));
    }

    /**
     * Builds the summary of the goods of an order.
     *
     * @param lines the lines of the order
     * @param courier the courier the parcel is booked with
     * @return the summary, shortened to the limit of the courier
     */
    public static String itemSummary(List<PrefillLine> lines, Courier courier) {
        if (lines == null || lines.isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (PrefillLine line : lines) {
            if (builder.length() > 0) {
                builder.append(", ");
            }
            builder.append(line.quantity()).append(" x ").append(line.name());
        }
        return truncate(builder.toString(), courier.getMaxItemSummaryLength());
    }

    /**
     * Shortens a text to a maximum number of characters and marks it with an ellipsis.
     *
     * @param text the text to shorten
     * @param maximumLength the longest text that is kept as it is
     * @return the shortened text
     */
    public static String truncate(String text, int maximumLength) {
        if (text == null || text.length() <= maximumLength) {
            return text == null ? "" : text;
        }
        if (maximumLength <= 3) {
            return text.substring(0, Math.max(0, maximumLength));
        }
        return text.substring(0, maximumLength - 3) + "...";
    }
}
