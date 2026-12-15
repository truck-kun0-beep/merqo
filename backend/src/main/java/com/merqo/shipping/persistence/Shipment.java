package com.merqo.shipping.persistence;

import java.math.BigDecimal;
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
 * The booking record of one parcel.
 *
 * <p>Responsibility: hold what Merqo sent to the courier and what the courier answered, so the
 * history of what was sent stays complete.
 *
 * <p>The table is append only. A shipment is never edited: a rebooking writes a second row, so the
 * first booking is still visible. The current status of the parcel is not stored here either,
 * because it is derived from the events of {@link ShipmentEvent}.
 *
 * <p>The recipient is a snapshot. The address of the order may be edited later, but the parcel that
 * left the warehouse keeps the address it left with.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Mapping</b> - the class describes how the booking record is stored.
 *   <li><b>Immutability by convention</b> - the class has no setters at all, because a row of this
 *       table must never change.
 * </ul>
 */
@Entity
@Table(name = "shipments")
public class Shipment extends TenantOwned {

    /** How the parcel was booked. */
    public enum Source {
        /** The courier booked it through its API. */
        API,
        /** Staff wrote the consignment number down by hand. */
        MANUAL
    }

    @Id private UUID id;

    @Column(name = "shipment_number", nullable = false, length = 30)
    private String shipmentNumber;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "courier", nullable = false, length = 20)
    private Courier courier;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 10)
    private Source source;

    @Column(name = "consignment_id", nullable = false, length = 80)
    private String consignmentId;

    @Column(name = "tracking_code", length = 80)
    private String trackingCode;

    @Column(name = "merchant_ref", length = 60)
    private String merchantRef;

    @Column(name = "recipient_name", nullable = false, length = 160)
    private String recipientName;

    @Column(name = "recipient_phone", nullable = false, length = 40)
    private String recipientPhone;

    @Column(name = "recipient_address", nullable = false, columnDefinition = "text")
    private String recipientAddress;

    @Column(name = "city_id", length = 60)
    private String cityId;

    @Column(name = "city_name", length = 160)
    private String cityName;

    @Column(name = "zone_id", length = 60)
    private String zoneId;

    @Column(name = "zone_name", length = 160)
    private String zoneName;

    @Column(name = "area_id", length = 60)
    private String areaId;

    @Column(name = "area_name", length = 160)
    private String areaName;

    @Column(name = "cod_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal codAmount;

    @Column(name = "weight_kg", nullable = false, precision = 6, scale = 2)
    private BigDecimal weightKg;

    @Column(name = "item_summary", length = 500)
    private String itemSummary;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "booked_by", nullable = false)
    private UUID bookedBy;

    @Column(name = "booked_at", nullable = false)
    private Instant bookedAt;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    /** Required by JPA. */
    protected Shipment() {}

    /**
     * Creates the booking record of a parcel.
     *
     * @param id the id
     * @param shipmentNumber the human readable number, for example {@code SHP-000001}
     * @param orderId the order the parcel belongs to
     * @param courier the courier that owns the parcel
     * @param source whether the courier booked it or staff wrote it down
     * @param consignmentId the identifier of the parcel at the courier
     * @param trackingCode the tracking code of the parcel, may be {@code null}
     * @param merchantRef the reference Merqo sent, which is the order number
     * @param recipientName the name of the recipient
     * @param recipientPhone the phone number of the recipient
     * @param recipientAddress the address of the recipient
     * @param cityId the courier city identifier, may be {@code null}
     * @param cityName the name of the city, may be {@code null}
     * @param zoneId the courier zone identifier, may be {@code null}
     * @param zoneName the name of the zone, may be {@code null}
     * @param areaId the courier area identifier, may be {@code null}
     * @param areaName the name of the area, may be {@code null}
     * @param codAmount the cash the courier collects
     * @param weightKg the weight of the parcel in kilogram
     * @param itemSummary the summary of the goods
     * @param note the note for the rider, may be {@code null}
     * @param bookedBy the staff member who booked the parcel
     * @param bookedAt when the parcel was booked
     * @param demoKey the stable key of the demo seeder, may be {@code null}
     */
    public Shipment(
            UUID id,
            String shipmentNumber,
            UUID orderId,
            Courier courier,
            Source source,
            String consignmentId,
            String trackingCode,
            String merchantRef,
            String recipientName,
            String recipientPhone,
            String recipientAddress,
            String cityId,
            String cityName,
            String zoneId,
            String zoneName,
            String areaId,
            String areaName,
            BigDecimal codAmount,
            BigDecimal weightKg,
            String itemSummary,
            String note,
            UUID bookedBy,
            Instant bookedAt,
            String demoKey) {
        this.id = id;
        this.shipmentNumber = shipmentNumber;
        this.orderId = orderId;
        this.courier = courier;
        this.source = source;
        this.consignmentId = consignmentId;
        this.trackingCode = trackingCode;
        this.merchantRef = merchantRef;
        this.recipientName = recipientName;
        this.recipientPhone = recipientPhone;
        this.recipientAddress = recipientAddress;
        this.cityId = cityId;
        this.cityName = cityName;
        this.zoneId = zoneId;
        this.zoneName = zoneName;
        this.areaId = areaId;
        this.areaName = areaName;
        this.codAmount = codAmount;
        this.weightKg = weightKg;
        this.itemSummary = itemSummary;
        this.note = note;
        this.bookedBy = bookedBy;
        this.bookedAt = bookedAt;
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
     * The human readable number of the parcel.
     *
     * @return the shipment number
     */
    public String getShipmentNumber() {
        return shipmentNumber;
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
     * The courier that owns the parcel.
     *
     * @return the courier
     */
    public Courier getCourier() {
        return courier;
    }

    /**
     * Whether the courier booked the parcel or staff wrote it down.
     *
     * @return the source
     */
    public Source getSource() {
        return source;
    }

    /**
     * The identifier of the parcel at the courier.
     *
     * @return the consignment id
     */
    public String getConsignmentId() {
        return consignmentId;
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
     * The reference Merqo sent to the courier.
     *
     * @return the merchant reference, or {@code null}
     */
    public String getMerchantRef() {
        return merchantRef;
    }

    /**
     * The name of the recipient.
     *
     * @return the recipient name
     */
    public String getRecipientName() {
        return recipientName;
    }

    /**
     * The phone number of the recipient.
     *
     * @return the recipient phone
     */
    public String getRecipientPhone() {
        return recipientPhone;
    }

    /**
     * The address of the recipient.
     *
     * @return the recipient address
     */
    public String getRecipientAddress() {
        return recipientAddress;
    }

    /**
     * The courier city identifier.
     *
     * @return the city id, or {@code null}
     */
    public String getCityId() {
        return cityId;
    }

    /**
     * The name of the city.
     *
     * @return the city name, or {@code null}
     */
    public String getCityName() {
        return cityName;
    }

    /**
     * The courier zone identifier.
     *
     * @return the zone id, or {@code null}
     */
    public String getZoneId() {
        return zoneId;
    }

    /**
     * The name of the zone.
     *
     * @return the zone name, or {@code null}
     */
    public String getZoneName() {
        return zoneName;
    }

    /**
     * The courier area identifier.
     *
     * @return the area id, or {@code null}
     */
    public String getAreaId() {
        return areaId;
    }

    /**
     * The name of the area.
     *
     * @return the area name, or {@code null}
     */
    public String getAreaName() {
        return areaName;
    }

    /**
     * The cash the courier collects.
     *
     * @return the COD amount
     */
    public BigDecimal getCodAmount() {
        return codAmount;
    }

    /**
     * The weight of the parcel in kilogram.
     *
     * @return the weight
     */
    public BigDecimal getWeightKg() {
        return weightKg;
    }

    /**
     * The summary of the goods.
     *
     * @return the item summary, or {@code null}
     */
    public String getItemSummary() {
        return itemSummary;
    }

    /**
     * The note for the rider.
     *
     * @return the note, or {@code null}
     */
    public String getNote() {
        return note;
    }

    /**
     * The staff member who booked the parcel.
     *
     * @return the id of the staff member
     */
    public UUID getBookedBy() {
        return bookedBy;
    }

    /**
     * When the parcel was booked.
     *
     * @return the moment of the booking
     */
    public Instant getBookedAt() {
        return bookedAt;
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
