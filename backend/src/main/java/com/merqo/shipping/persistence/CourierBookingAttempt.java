package com.merqo.shipping.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.shipping.domain.BookingOutcome;
import com.merqo.shipping.domain.Courier;
import com.merqo.tenancy.TenantOwned;

/**
 * The operational state of one attempt to book a parcel.
 *
 * <p>Responsibility: remember that a booking was started, how it ended and which idempotency key it
 * used, so a second parcel is never booked for one order after a timeout.
 *
 * <p>The table is mutable on purpose. It is the bookkeeping of the booking, not a business record.
 * The attempt is written before the courier is called and finished afterwards, so an interrupted
 * booking stays visible instead of disappearing.
 *
 * <p>The error message never carries personal data and never carries a secret. The request hash
 * holds a hash, not the request.
 *
 * <p>OOP concept: <b>Mapping</b> with an enum that carries its own state.
 */
@Entity
@Table(name = "courier_booking_attempts")
public class CourierBookingAttempt extends TenantOwned {

    @Id private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "courier", nullable = false, length = 20)
    private Courier courier;

    @Column(name = "idempotency_key", nullable = false, length = 80)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 128)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 12)
    private BookingOutcome state;

    @Column(name = "error_code", length = 80)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "shipment_id")
    private UUID shipmentId;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    /** Required by JPA. */
    protected CourierBookingAttempt() {}

    /**
     * Creates a running booking attempt.
     *
     * @param id the id
     * @param orderId the order the parcel belongs to
     * @param courier the courier the parcel is booked with
     * @param idempotencyKey the key that makes the booking repeatable
     * @param requestHash the hash of the request, so a reused key with another payload is caught
     * @param requestedBy the staff member who started the booking
     * @param startedAt when the attempt was started
     */
    public CourierBookingAttempt(
            UUID id,
            UUID orderId,
            Courier courier,
            String idempotencyKey,
            String requestHash,
            UUID requestedBy,
            Instant startedAt) {
        this.id = id;
        this.orderId = orderId;
        this.courier = courier;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.state = BookingOutcome.REQUESTED;
        this.requestedBy = requestedBy;
        this.startedAt = startedAt;
    }

    /**
     * The id of the row.
     *
     * @return the id
     */
    public UUID getId() {
        return id;
    }

    /**
     * The order the parcel belongs to.
     *
     * @return the order id
     */
    public UUID getOrderId() {
        return orderId;
    }

    /**
     * The courier the parcel is booked with.
     *
     * @return the courier
     */
    public Courier getCourier() {
        return courier;
    }

    /**
     * The key that makes the booking repeatable.
     *
     * @return the idempotency key
     */
    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    /**
     * The hash of the request.
     *
     * @return the request hash
     */
    public String getRequestHash() {
        return requestHash;
    }

    /**
     * The state of the attempt.
     *
     * @return the state
     */
    public BookingOutcome getState() {
        return state;
    }

    /**
     * The code of the failure, when the attempt failed.
     *
     * @return the error code, or {@code null}
     */
    public String getErrorCode() {
        return errorCode;
    }

    /**
     * The message of the failure, cleaned up so it carries no secret and no personal data.
     *
     * @return the error message, or {@code null}
     */
    public String getErrorMessage() {
        return errorMessage;
    }

    /**
     * The parcel the booking produced.
     *
     * @return the shipment id, or {@code null}
     */
    public UUID getShipmentId() {
        return shipmentId;
    }

    /**
     * The staff member who started the booking.
     *
     * @return the id of the staff member
     */
    public UUID getRequestedBy() {
        return requestedBy;
    }

    /**
     * When the attempt was started.
     *
     * @return the moment of the start
     */
    public Instant getStartedAt() {
        return startedAt;
    }

    /**
     * When the attempt ended.
     *
     * @return the moment of the end, or {@code null} while it is still running
     */
    public Instant getFinishedAt() {
        return finishedAt;
    }

    /**
     * Finishes the attempt.
     *
     * @param state the state the attempt ended in
     * @param errorCode the code of the failure, or {@code null}
     * @param errorMessage the message of the failure, or {@code null}
     * @param shipmentId the parcel the booking produced, or {@code null}
     * @param finishedAt when the attempt ended
     */
    public void finish(
            BookingOutcome state,
            String errorCode,
            String errorMessage,
            UUID shipmentId,
            Instant finishedAt) {
        this.state = state;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage;
        this.shipmentId = shipmentId;
        this.finishedAt = finishedAt;
    }
}
