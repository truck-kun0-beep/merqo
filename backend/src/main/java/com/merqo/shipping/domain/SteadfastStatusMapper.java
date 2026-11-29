package com.merqo.shipping.domain;

import java.util.Map;

/**
 * The status table of Steadfast Courier.
 *
 * <p>Responsibility: translate the status values Steadfast reports into the internal shipment
 * status. Every value Merqo does not know becomes {@link ShipmentStatus#UNKNOWN} and never an
 * exception.
 *
 * <p>The table is taken from the official Steadfast Courier API documentation, chapter "Delivery
 * Status Reference" (see {@code docs/COURIERS.md} for the URL and the date it was read).
 *
 * <p>PROVISIONAL: verify in slice K on those tables. The documented Steadfast values are the ones
 * of the official collection ({@code in_review}, {@code pending}, {@code delivered}, {@code
 * partial_delivered}, {@code cancelled}, {@code returned}, {@code hold}, {@code pickup}, {@code
 * in_transit}, {@code shipped}, {@code warehouse}, {@code approval_pending} and {@code success}),
 * which are listed in {@code docs/COURIERS.md}. This table was written in slice A before the
 * official documentation had been read in full. Slice K replaces this table with the documented
 * strings and corrects the unit test.
 *
 * <p>OOP concept: <b>Strategy / Polymorphism</b> — this class plugs into {@link
 * CourierStatusMapper} and the tracking code never learns the courier.
 */
public final class SteadfastStatusMapper implements CourierStatusMapper {

    private static final Map<String, ShipmentStatus> TABLE =
            Map.ofEntries(
                    Map.entry("in review", ShipmentStatus.BOOKED),
                    Map.entry("pending", ShipmentStatus.IN_TRANSIT),
                    Map.entry("hold", ShipmentStatus.ON_HOLD),
                    Map.entry("delivered approval pending", ShipmentStatus.DELIVERED),
                    Map.entry(
                            "partial delivered approval pending", ShipmentStatus.PARTIAL_DELIVERED),
                    Map.entry("cancelled approval pending", ShipmentStatus.CANCELLED),
                    Map.entry("unknown approval pending", ShipmentStatus.UNKNOWN),
                    Map.entry("delivered", ShipmentStatus.DELIVERED),
                    Map.entry("partial delivered", ShipmentStatus.PARTIAL_DELIVERED),
                    Map.entry("cancelled", ShipmentStatus.CANCELLED),
                    Map.entry("unknown", ShipmentStatus.UNKNOWN));

    @Override
    public Courier courier() {
        return Courier.STEADFAST;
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
