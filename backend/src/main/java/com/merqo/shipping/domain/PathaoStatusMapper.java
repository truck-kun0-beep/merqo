package com.merqo.shipping.domain;

import java.util.Map;

/**
 * The status table of Pathao Courier.
 *
 * <p>Responsibility: translate the status slugs Pathao reports into the internal shipment status.
 * Every slug Merqo does not know becomes {@link ShipmentStatus#UNKNOWN} and never an exception.
 *
 * <p>The table is taken from the official Pathao Courier Merchant API documentation, chapter
 * "Status Lifecycle" (see {@code docs/COURIERS.md} for the URL and the date it was read).
 *
 * <p>OOP concept: <b>Strategy / Polymorphism</b> — this class plugs into {@link
 * CourierStatusMapper} and the tracking code never learns the courier.
 */
public final class PathaoStatusMapper implements CourierStatusMapper {

    private static final Map<String, ShipmentStatus> TABLE =
            Map.ofEntries(
                    Map.entry("pending", ShipmentStatus.BOOKED),
                    Map.entry("assigned", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("picked", ShipmentStatus.PICKED_UP),
                    Map.entry("in transit", ShipmentStatus.IN_TRANSIT),
                    Map.entry("out for delivery", ShipmentStatus.OUT_FOR_DELIVERY),
                    Map.entry("on hold", ShipmentStatus.ON_HOLD),
                    Map.entry("delivered", ShipmentStatus.DELIVERED),
                    Map.entry("returning", ShipmentStatus.RETURNING),
                    Map.entry("returned", ShipmentStatus.RETURNED_TO_SENDER),
                    Map.entry("cancelled", ShipmentStatus.CANCELLED),
                    // "Paid" is the settlement status: the cash was remitted, so the parcel was
                    // delivered. It never replaces the delivered event.
                    Map.entry("paid", ShipmentStatus.DELIVERED));

    @Override
    public Courier courier() {
        return Courier.PATHAO;
    }

    @Override
    public ShipmentStatus map(String rawStatus) {
        String key = normalize(rawStatus);
        if (key.isEmpty()) {
            return ShipmentStatus.UNKNOWN;
        }
        return TABLE.getOrDefault(key, ShipmentStatus.UNKNOWN);
    }
}
