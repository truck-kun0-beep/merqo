package com.merqo.shipping.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.shipping.domain.Courier;
import com.merqo.tenancy.TenantOwned;

/**
 * The state of one parcel of the simulated courier.
 *
 * <p>Responsibility: remember what the mock courier knows about a parcel, so the simulator, the
 * poller and the booking flow all see the same thing.
 *
 * <p>The table is mutable on purpose. It holds the operational state of the simulator, not a
 * business record, so the Demo Console writes it again whenever a status is simulated.
 *
 * <p>OOP concept: <b>Mapping</b> with an enum that carries its own identity.
 */
@Entity
@Table(name = "mock_courier_state")
public class MockCourierState extends TenantOwned {

    @Id private UUID id;

    @Column(name = "consignment_id", nullable = false, length = 80)
    private String consignmentId;

    @Column(name = "raw_status", nullable = false, length = 60)
    private String rawStatus;

    @Column(name = "collected_amount", precision = 14, scale = 2)
    private java.math.BigDecimal collectedAmount;

    @Column(name = "delivery_charge", precision = 14, scale = 2)
    private java.math.BigDecimal deliveryCharge;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "courier", nullable = false, length = 20)
    private Courier courier;

    @Column(name = "merchant_ref", length = 60)
    private String merchantRef;

    @Column(name = "tracking_code", length = 80)
    private String trackingCode;

    @Column(name = "recipient_name", length = 160)
    private String recipientName;

    @Column(name = "recipient_phone", length = 40)
    private String recipientPhone;

    @Column(name = "recipient_address", columnDefinition = "text")
    private String recipientAddress;

    @Column(name = "cod_amount", nullable = false, precision = 14, scale = 2)
    private java.math.BigDecimal codAmount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    /** Required by JPA. */
    protected MockCourierState() {}

    /**
     * Creates the state of a simulated parcel.
     *
     * @param id the id
     * @param courier the courier
     * @param consignmentId the identifier of the parcel
     * @param rawStatus the status the simulator reports
     * @param collectedAmount the cash the simulator says was collected
     * @param deliveryCharge the delivery charge the simulator reports
     * @param updatedAt when the state was written
     * @param merchantRef the reference Merqo sent to the courier
     * @param trackingCode the tracking code of the parcel
     * @param recipientName the name of the recipient
     * @param recipientPhone the phone number of the recipient
     * @param recipientAddress the address of the recipient
     * @param codAmount the cash the simulated courier collects
     * @param createdAt when the parcel was booked
     * @param demoKey the stable key of the demo seeder
     */
    public MockCourierState(
            UUID id,
            Courier courier,
            String consignmentId,
            String rawStatus,
            java.math.BigDecimal collectedAmount,
            java.math.BigDecimal deliveryCharge,
            Instant updatedAt,
            String merchantRef,
            String trackingCode,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            java.math.BigDecimal codAmount,
            Instant createdAt,
            String demoKey) {
        this.id = id;
        this.courier = courier;
        this.consignmentId = consignmentId;
        this.rawStatus = rawStatus;
        this.collectedAmount = collectedAmount;
        this.deliveryCharge = deliveryCharge;
        this.updatedAt = updatedAt;
        this.merchantRef = merchantRef;
        this.trackingCode = trackingCode;
        this.recipientName = recipientName;
        this.recipientPhone = recipientPhone;
        this.recipientAddress = recipientAddress;
        this.codAmount = codAmount;
        this.createdAt = createdAt;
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
     * The courier of the simulated parcel.
     *
     * @return the courier
     */
    public Courier getCourier() {
        return courier;
    }

    /**
     * The identifier of the parcel.
     *
     * @return the consignment id
     */
    public String getConsignmentId() {
        return consignmentId;
    }

    /**
     * The status the simulator reports.
     *
     * @return the raw status
     */
    public String getRawStatus() {
        return rawStatus;
    }

    /**
     * The cash the simulator says was collected.
     *
     * @return the collected amount, or {@code null}
     */
    public java.math.BigDecimal getCollectedAmount() {
        return collectedAmount;
    }

    /**
     * The delivery charge the simulator reports.
     *
     * @return the delivery charge, or {@code null}
     */
    public java.math.BigDecimal getDeliveryCharge() {
        return deliveryCharge;
    }

    /**
     * When the state was written.
     *
     * @return the moment of the write
     */
    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /**
     * The reference Merqo sent to the courier.
     *
     * @return the merchant reference, or {@code null}
     */
    public String getMerchantRef() {
        return merchantRef;
    }

    /**
     * The tracking code of the parcel.
     *
     * @return the tracking code, or {@code null}
     */
    public String getTrackingCode() {
        return trackingCode;
    }

    /**
     * The name of the recipient.
     *
     * @return the recipient name, or {@code null}
     */
    public String getRecipientName() {
        return recipientName;
    }

    /**
     * The phone number of the recipient.
     *
     * @return the recipient phone, or {@code null}
     */
    public String getRecipientPhone() {
        return recipientPhone;
    }

    /**
     * The address of the recipient.
     *
     * @return the recipient address, or {@code null}
     */
    public String getRecipientAddress() {
        return recipientAddress;
    }

    /**
     * The cash the simulated courier collects.
     *
     * @return the COD amount
     */
    public java.math.BigDecimal getCodAmount() {
        return codAmount;
    }

    /**
     * When the parcel was booked.
     *
     * @return the creation moment
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * The stable key of the demo seeder.
     *
     * @return the demo key, or {@code null}
     */
    public String getDemoKey() {
        return demoKey;
    }

    /**
     * Writes a new status of the simulator.
     *
     * @param rawStatus the new status
     * @param collectedAmount the cash the simulator says was collected
     * @param deliveryCharge the delivery charge the simulator reports
     * @param updatedAt when it happened
     */
    public void simulate(
            String rawStatus,
            java.math.BigDecimal collectedAmount,
            java.math.BigDecimal deliveryCharge,
            Instant updatedAt) {
        this.rawStatus = rawStatus;
        this.collectedAmount = collectedAmount;
        this.deliveryCharge = deliveryCharge;
        this.updatedAt = updatedAt;
    }

    /**
     * Sets the stable key of the demo seeder.
     *
     * @param demoKey the new key
     */
    public void setDemoKey(String demoKey) {
        this.demoKey = demoKey;
    }
}
