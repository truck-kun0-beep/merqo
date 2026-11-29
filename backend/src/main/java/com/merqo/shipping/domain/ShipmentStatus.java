package com.merqo.shipping.domain;

/**
 * Lifecycle states of one parcel, as Merqo names them.
 *
 * <p>Responsibility: give every courier status one internal name, and tell whether the parcel is
 * still on its way, whether the courier will not report anything else about it, whether a return
 * may still arrive, and how far along the delivery it is.
 *
 * <p>The internal names are Merqo's own. The courier strings are translated by a {@link
 * CourierStatusMapper}, so a courier that renames a status only changes its own mapper.
 *
 * <p>OOP concept: <b>Enums with behaviour</b> — the rank and the flags travel on the constant
 * instead of being scattered over switches in the services.
 */
public enum ShipmentStatus {
    /** The parcel is booked and the courier has not picked it up yet. */
    BOOKED(10, true, false, false),

    /** A rider is assigned and the pickup is still to happen. */
    PICKUP_PENDING(20, true, false, false),

    /** The rider collected the parcel from the warehouse. */
    PICKED_UP(30, true, false, false),

    /** The parcel is moving through the courier network. */
    IN_TRANSIT(40, true, false, false),

    /** The rider left for the customer with the parcel. */
    OUT_FOR_DELIVERY(50, true, false, false),

    /** The delivery is on hold. A hold never stops the parcel from moving on. */
    ON_HOLD(45, true, false, false),

    /** The customer received the parcel and the cash was collected. */
    DELIVERED(60, false, true, true),

    /**
     * The customer took part of the parcel.
     *
     * <p>The status is not final for the courier: staff still resolve it, and the resolution moves
     * the shipment on to {@link #DELIVERED}.
     */
    PARTIAL_DELIVERED(55, false, false, true),

    /** The delivery attempt failed and the parcel is coming back. */
    DELIVERY_FAILED(52, true, false, true),

    /** The parcel is on its way back to the warehouse. */
    RETURNING(70, true, false, true),

    /** The parcel is back at the warehouse. */
    RETURNED_TO_SENDER(80, false, true, false),

    /** The shipment was cancelled before the pickup. */
    CANCELLED(90, false, true, false),

    /** The courier reported something Merqo does not know. */
    UNKNOWN(0, true, false, false);

    private final int rank;
    private final boolean active;
    private final boolean terminalForCourier;
    private final boolean allowsReturn;

    ShipmentStatus(int rank, boolean active, boolean terminalForCourier, boolean allowsReturn) {
        this.rank = rank;
        this.active = active;
        this.terminalForCourier = terminalForCourier;
        this.allowsReturn = allowsReturn;
    }

    /**
     * How far along the delivery this status is. A bigger rank is further along.
     *
     * @return the progression rank
     */
    public int getRank() {
        return rank;
    }

    /**
     * Whether the parcel is still on its way, so the shipment counts as active.
     *
     * @return {@code true} while the courier may still report something
     */
    public boolean isActive() {
        return active;
    }

    /**
     * Whether the courier will not report anything else about this parcel.
     *
     * @return {@code true} for the final statuses
     */
    public boolean isTerminalForCourier() {
        return terminalForCourier;
    }

    /**
     * Whether goods of this shipment may still come back to the warehouse.
     *
     * @return {@code true} when a return may still arrive
     */
    public boolean allowsReturn() {
        return allowsReturn;
    }
}
