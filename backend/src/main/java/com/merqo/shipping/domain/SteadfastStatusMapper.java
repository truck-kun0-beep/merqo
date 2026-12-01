package com.merqo.shipping.domain;

import java.util.Map;

/**
 * The status table of Steadfast Courier.
 *
 * <p>Responsibility: translate the official status values Steadfast reports into the internal
 * shipment status. Every value Merqo does not know becomes {@link ShipmentStatus#UNKNOWN} and never
 * an exception.
 *
 * <p>The table matches the official Steadfast Courier API documentation (see {@code
 * docs/COURIERS.md} section 2.5 for exact URLs and the date read).
 *
 * <p>OOP concept: <b>Strategy / Polymorphism</b> — this class plugs into {@link
 * CourierStatusMapper} and the tracking code never learns the courier.
 */
public final class SteadfastStatusMapper implements CourierStatusMapper {

    private static final Map<String, ShipmentStatus> TABLE =
            Map.ofEntries(
                    Map.entry("in review", ShipmentStatus.BOOKED),
                    Map.entry("warehouse", ShipmentStatus.BOOKED),
                    Map.entry("pickup", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("pending", ShipmentStatus.IN_TRANSIT),
                    Map.entry("in transit", ShipmentStatus.IN_TRANSIT),
                    Map.entry("shipped", ShipmentStatus.IN_TRANSIT),
                    Map.entry("hold", ShipmentStatus.ON_HOLD),
                    Map.entry("delivered", ShipmentStatus.DELIVERED),
                    Map.entry("partial delivered", ShipmentStatus.PARTIAL_DELIVERED),
                    Map.entry("cancelled", ShipmentStatus.CANCELLED),
                    Map.entry("returned", ShipmentStatus.RETURNED_TO_SENDER),
                    Map.entry("approval pending", ShipmentStatus.UNKNOWN),
                    Map.entry("success", ShipmentStatus.UNKNOWN));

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
