package com.merqo.shipping.domain;

/**
 * Decides whether a new shipment status may follow the current one.
 *
 * <p>Responsibility: answer one question — may this status follow that one — with exactly one of
 * three answers, so the poller, the manual refresh, the manual override and the simulator all
 * behave the same way.
 *
 * <p>The rules:
 *
 * <ul>
 *   <li>A status that is already the current one is ignored. A repeated event is harmless.
 *   <li>A status that is behind the current one is ignored as well, because couriers report late
 *       and out of order. Nothing is written and nothing fails.
 *   <li>A status that arrives after a final status is rejected, because the parcel is finished.
 *       {@code IN_TRANSIT} after {@code DELIVERED} is the clearest example.
 *   <li>{@code ON_HOLD} and {@code UNKNOWN} never block the progress. A hold may appear at any
 *       moment and the parcel continues afterwards.
 *   <li>{@code RETURNING} may follow any status that is not final, because a parcel may come back
 *       from any point of the journey.
 * </ul>
 *
 * <p>OOP concept: <b>Policy object</b> — the state machine lives in one place instead of in
 * scattered {@code if} statements of four different services.
 */
public final class ShipmentStatusProgression {

    /** What the service should do with an incoming status. */
    public enum Decision {
        /** The status may be applied and written as a new shipment event. */
        APPLY,
        /** The status is a repeat or a late event. Nothing is written and nothing fails. */
        IGNORE,
        /** The status may not follow the current one. The caller reports a conflict. */
        REJECT
    }

    private ShipmentStatusProgression() {
        // Utility class: not meant to be instantiated.
    }

    /**
     * Decides what may happen to a shipment that receives a new status.
     *
     * @param current the status the shipment has now, {@code null} for a shipment without any event
     *     yet
     * @param incoming the status that was just reported
     * @return the decision
     */
    public static Decision decide(ShipmentStatus current, ShipmentStatus incoming) {
        if (incoming == null) {
            return Decision.IGNORE;
        }
        if (current == null) {
            return Decision.APPLY;
        }
        if (current == incoming) {
            return Decision.IGNORE;
        }
        if (current.isTerminalForCourier()) {
            return Decision.REJECT;
        }
        if (incoming == ShipmentStatus.ON_HOLD || incoming == ShipmentStatus.UNKNOWN) {
            return Decision.APPLY;
        }
        if (current == ShipmentStatus.ON_HOLD) {
            return Decision.APPLY;
        }
        if (incoming == ShipmentStatus.RETURNING) {
            return Decision.APPLY;
        }
        if (incoming.getRank() > current.getRank()) {
            return Decision.APPLY;
        }
        return Decision.IGNORE;
    }

    /**
     * Whether a new status may be written as an event for a shipment.
     *
     * <p>Only {@link Decision#APPLY} writes a new event. A repeated or late event is ignored and a
     * regression is refused, so the caller never writes an event it would have to undo.
     *
     * @param current the status the shipment has now, {@code null} for a shipment without any event
     *     yet
     * @param incoming the status that was just reported
     * @return {@code true} when the event may be written
     */
    public static boolean mayApply(ShipmentStatus current, ShipmentStatus incoming) {
        return decide(current, incoming) == Decision.APPLY;
    }
}
