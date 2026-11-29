package com.merqo.shipping.adapter;

import java.util.Map;

import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.CourierStatusMapper;
import com.merqo.shipping.domain.ShipmentStatus;

/**
 * The status table of the simulated courier.
 *
 * <p>Responsibility: translate the raw status strings the Demo Console writes into the internal
 * shipment status.
 *
 * <p>The table holds the readable spellings that the simulator uses, for both couriers. The two
 * real couriers bring their own tables, so the tracking code never knows which courier it is
 * talking to.
 *
 * <p>OOP concept: <b>Strategy / Polymorphism</b> — this class plugs into {@link
 * CourierStatusMapper}.
 */
public final class MockStatusMapper implements CourierStatusMapper {

    private static final Map<String, ShipmentStatus> TABLE =
            Map.ofEntries(
                    Map.entry("booked", ShipmentStatus.BOOKED),
                    Map.entry("pending", ShipmentStatus.BOOKED),
                    Map.entry("assigned", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("pickup pending", ShipmentStatus.PICKUP_PENDING),
                    Map.entry("picked", ShipmentStatus.PICKED_UP),
                    Map.entry("picked up", ShipmentStatus.PICKED_UP),
                    Map.entry("in transit", ShipmentStatus.IN_TRANSIT),
                    Map.entry("shipped", ShipmentStatus.IN_TRANSIT),
                    Map.entry("out for delivery", ShipmentStatus.OUT_FOR_DELIVERY),
                    Map.entry("on hold", ShipmentStatus.ON_HOLD),
                    Map.entry("hold", ShipmentStatus.ON_HOLD),
                    Map.entry("delivered", ShipmentStatus.DELIVERED),
                    Map.entry("partial delivered", ShipmentStatus.PARTIAL_DELIVERED),
                    Map.entry("delivery failed", ShipmentStatus.DELIVERY_FAILED),
                    Map.entry("returning", ShipmentStatus.RETURNING),
                    Map.entry("return", ShipmentStatus.RETURNING),
                    Map.entry("returned", ShipmentStatus.RETURNED_TO_SENDER),
                    Map.entry("returned to sender", ShipmentStatus.RETURNED_TO_SENDER),
                    Map.entry("cancelled", ShipmentStatus.CANCELLED));

    private final Courier courier;

    /**
     * Creates the status table of one courier.
     *
     * @param courier the courier this table serves
     */
    public MockStatusMapper(Courier courier) {
        this.courier = courier;
    }

    @Override
    public Courier courier() {
        return courier;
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
