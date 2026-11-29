package com.merqo.shipping.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import com.merqo.common.time.BusinessTime;

/**
 * Decides whether an active shipment has been silent for too long.
 *
 * <p>Responsibility: find the shipments that nobody heard from for too long, so staff can look at
 * them.
 *
 * <p>The rule: a shipment is stale when its latest event is older than the number of days in the
 * setting {@code shipping.stale_days}, counted in {@code Asia/Dhaka} calendar days. The days are
 * counted from the day of the event to today in the shop's own time zone, so a parcel that was last
 * seen on the twentieth becomes stale at the beginning of the twenty sixth, and not six hours later
 * or earlier because of the time zone.
 *
 * <p>OOP concept: <b>Policy object with an injected clock</b> — the same day boundary behaviour as
 * the COD gap rule, so both are unit tested with a fixed clock.
 */
public final class StaleShipmentPolicy {

    /** The number of days a shipment may be silent before it counts as stale. */
    public static final int DEFAULT_STALE_DAYS = 5;

    private StaleShipmentPolicy() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Whether an active shipment is stale.
     *
     * @param status the current status of the shipment
     * @param latestEventAt when the last event was recorded, {@code null} when there was none
     * @param staleDays the number of silent days that count as stale
     * @param clock the time source
     * @return {@code true} when the shipment is active and silent for too long
     */
    public static boolean isStale(
            ShipmentStatus status, Instant latestEventAt, int staleDays, Clock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        if (status == null || !status.isActive()) {
            return false;
        }
        if (latestEventAt == null) {
            return true;
        }
        int days = staleDays > 0 ? staleDays : DEFAULT_STALE_DAYS;
        LocalDate lastSeen = BusinessTime.toBusinessDate(latestEventAt);
        LocalDate today = BusinessTime.today(clock);
        long ageDays = ChronoUnit.DAYS.between(lastSeen, today);
        return ageDays >= days;
    }
}
