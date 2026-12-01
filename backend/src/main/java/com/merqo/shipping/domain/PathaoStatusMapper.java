package com.merqo.shipping.domain;

import java.util.Map;

/**
 * The status table of Pathao Courier.
 *
 * <p>Responsibility: translate the official status slugs Pathao reports into the internal shipment
 * status. Every slug Merqo does not know becomes {@link ShipmentStatus#UNKNOWN} and never an
 * exception.
 *
 * <p>The table matches the official Pathao Courier Merchant API documentation (see {@code
 * docs/COURIERS.md} section 1.4 and 1.6 for exact URLs and the date read).
 *
 * <p>OOP concept: <b>Strategy / Polymorphism</b> — this class plugs into {@link
 * CourierStatusMapper} and the tracking code never learns the courier.
 */
public final class PathaoStatusMapper implements CourierStatusMapper {

    private static final Map<String, ShipmentStatus> TABLE =
            Map.ofEntries(
                    Map.entry("order created", ShipmentStatus.BOOKED),
                    Map.entry("order updated", ShipmentStatus.BOOKED),
                    Map.entry("pending", ShipmentStatus.BOOKED),
                    Map.entry("store created", ShipmentStatus.BOOKED),
                    Map.entry("store updated", ShipmentStatus.BOOKED),
                    Map.entry("pickup requested", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("assigned for pickup", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("pickup failed", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("picked", ShipmentStatus.PICKED_UP),
                    Map.entry("pickup cancelled", ShipmentStatus.CANCELLED),
                    Map.entry("at the sorting hub", ShipmentStatus.IN_TRANSIT),
                    Map.entry("in transit", ShipmentStatus.IN_TRANSIT),
                    Map.entry("received at last mile hub", ShipmentStatus.IN_TRANSIT),
                    Map.entry("assigned for delivery", ShipmentStatus.OUT_FOR_DELIVERY),
                    Map.entry("delivered", ShipmentStatus.DELIVERED),
                    Map.entry("payment invoice", ShipmentStatus.DELIVERED),
                    Map.entry("partial delivery", ShipmentStatus.PARTIAL_DELIVERED),
                    Map.entry("delivery failed", ShipmentStatus.DELIVERY_FAILED),
                    Map.entry("on hold", ShipmentStatus.ON_HOLD),
                    Map.entry("return", ShipmentStatus.RETURNING),
                    Map.entry("return id created", ShipmentStatus.RETURNING),
                    Map.entry("return in transit", ShipmentStatus.RETURNING),
                    Map.entry("exchange", ShipmentStatus.RETURNING),
                    Map.entry("returned to merchant", ShipmentStatus.RETURNED_TO_SENDER),
                    Map.entry("paid return", ShipmentStatus.RETURNED_TO_SENDER));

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
