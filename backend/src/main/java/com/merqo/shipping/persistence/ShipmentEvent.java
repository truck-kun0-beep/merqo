package com.merqo.shipping.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.tenancy.TenantOwned;

/**
 * One entry of the timeline of a parcel.
 *
 * <p>Responsibility: hold the status the courier reported, where the report came from and when it
 * happened.
 *
 * <p>The table is append only. The current status of a parcel is derived from these rows, so the
 * status is never stored on the shipment row itself and a parcel that was reported twice keeps both
 * reports.
 *
 * <p>A row is only written when the status really changed. A repeated status is not a new fact, so
 * no row is written for it.
 *
 * <p>OOP concept: <b>Mapping</b> with two enums that carry their own identity.
 */
@Entity
@Table(name = "shipment_events")
public class ShipmentEvent extends TenantOwned {

    /** Where the report came from. */
    public enum Source {
        /** The booking call itself. */
        BOOKING,
        /** The poller that asks the courier on its own schedule. */
        COURIER_POLL,
        /** The manual refresh a staff member asked for. */
        COURIER_REFRESH,
        /** A staff member set the status by hand. */
        MANUAL,
        /** The Demo Console simulated the status. */
        SIMULATOR
    }

    @Id private UUID id;

    @Column(name = "shipment_id", nullable = false)
    private UUID shipmentId;

    @Convert(converter = ShipmentStatusConverter.class)
    @Column(name = "status", nullable = false, length = 30)
    private ShipmentStatus status;

    @Column(name = "raw_status", length = 60)
    private String rawStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private Source source;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "reported_collected", precision = 14, scale = 2)
    private BigDecimal reportedCollected;

    @Column(name = "delivery_charge", precision = 14, scale = 2)
    private BigDecimal deliveryCharge;

    @Column(name = "reason", length = 40)
    private String reason;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "needs_review", nullable = false)
    private boolean needsReview;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    /** Required by JPA. */
    protected ShipmentEvent() {}

    /**
     * Creates one entry of the timeline.
     *
     * @param id the id
     * @param shipmentId the parcel the entry belongs to
     * @param status the internal status
     * @param rawStatus the status exactly as the courier wrote it, may be {@code null}
     * @param source where the report came from
     * @param actorId the staff member who reported it, may be {@code null}
     * @param occurredAt when it happened, the courier time if it gave one
     * @param recordedAt when Merqo wrote the row
     * @param reportedCollected the cash the courier says it collected, may be {@code null}
     * @param deliveryCharge the delivery charge the courier reported, may be {@code null}
     * @param reason the reason of a manual report, may be {@code null}
     * @param note a note, may be {@code null}
     * @param needsReview whether staff still have to look at this parcel
     * @param demoKey the stable key of the demo seeder, may be {@code null}
     */
    public ShipmentEvent(
            UUID id,
            UUID shipmentId,
            ShipmentStatus status,
            String rawStatus,
            Source source,
            UUID actorId,
            Instant occurredAt,
            Instant recordedAt,
            BigDecimal reportedCollected,
            BigDecimal deliveryCharge,
            String reason,
            String note,
            boolean needsReview,
            String demoKey) {
        this.id = id;
        this.shipmentId = shipmentId;
        this.status = status;
        this.rawStatus = rawStatus;
        this.source = source;
        this.actorId = actorId;
        this.occurredAt = occurredAt;
        this.recordedAt = recordedAt;
        this.reportedCollected = reportedCollected;
        this.deliveryCharge = deliveryCharge;
        this.reason = reason;
        this.note = note;
        this.needsReview = needsReview;
        this.demoKey = demoKey;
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
     * The parcel the entry belongs to.
     *
     * @return the shipment id
     */
    public UUID getShipmentId() {
        return shipmentId;
    }

    /**
     * The internal status.
     *
     * @return the status
     */
    public ShipmentStatus getStatus() {
        return status;
    }

    /**
     * The status exactly as the courier wrote it.
     *
     * @return the raw status, or {@code null}
     */
    public String getRawStatus() {
        return rawStatus;
    }

    /**
     * Where the report came from.
     *
     * @return the source
     */
    public Source getSource() {
        return source;
    }

    /**
     * The staff member who reported it.
     *
     * @return the actor id, or {@code null}
     */
    public UUID getActorId() {
        return actorId;
    }

    /**
     * When it happened.
     *
     * @return the moment it happened
     */
    public Instant getOccurredAt() {
        return occurredAt;
    }

    /**
     * When Merqo wrote the row.
     *
     * @return the moment of the write
     */
    public Instant getRecordedAt() {
        return recordedAt;
    }

    /**
     * The cash the courier says it collected.
     *
     * @return the reported amount, or {@code null}
     */
    public BigDecimal getReportedCollected() {
        return reportedCollected;
    }

    /**
     * The delivery charge the courier reported.
     *
     * @return the delivery charge, or {@code null}
     */
    public BigDecimal getDeliveryCharge() {
        return deliveryCharge;
    }

    /**
     * The reason of a manual report.
     *
     * @return the reason, or {@code null}
     */
    public String getReason() {
        return reason;
    }

    /**
     * The note.
     *
     * @return the note, or {@code null}
     */
    public String getNote() {
        return note;
    }

    /**
     * Whether staff still have to look at this parcel.
     *
     * @return {@code true} when the parcel needs a review
     */
    public boolean isNeedsReview() {
        return needsReview;
    }

    /**
     * The stable key of the demo seeder.
     *
     * @return the demo key, or {@code null}
     */
    public String getDemoKey() {
        return demoKey;
    }
}
