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
import com.merqo.shipping.domain.LocationCandidate.LocationKind;
import com.merqo.tenancy.TenantOwned;

/**
 * One cached city, zone or area of a courier.
 *
 * <p>Responsibility: hold one row of the cached location directory of a courier.
 *
 * <p>The table is mutable on purpose. It is a cache of what the courier told us, not a business
 * record, so a refresh rewrites the rows. The rows are never edited by hand.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Mapping</b> - the class describes how the cached row is stored.
 *   <li><b>Enums with behaviour</b> - the courier and the kind travel on the constant.
 * </ul>
 */
@Entity
@Table(name = "courier_locations")
public class CourierLocation extends TenantOwned {

    @Id private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "courier", nullable = false, length = 20)
    private Courier courier;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 10)
    private LocationKind kind;

    @Column(name = "external_id", nullable = false, length = 60)
    private String externalId;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "parent_external_id", length = 60)
    private String parentExternalId;

    @Column(name = "refreshed_at", nullable = false)
    private Instant refreshedAt;

    /** Required by JPA. */
    protected CourierLocation() {}

    /**
     * Creates a cached location.
     *
     * @param id the id
     * @param courier the courier
     * @param kind the kind of the location
     * @param externalId the identifier the courier knows this location by
     * @param name the name as the courier writes it
     * @param parentExternalId the identifier of the parent, {@code null} for a city
     * @param refreshedAt when the cache was written
     */
    public CourierLocation(
            UUID id,
            Courier courier,
            LocationKind kind,
            String externalId,
            String name,
            String parentExternalId,
            Instant refreshedAt) {
        this.id = id;
        this.courier = courier;
        this.kind = kind;
        this.externalId = externalId;
        this.name = name;
        this.parentExternalId = parentExternalId;
        this.refreshedAt = refreshedAt;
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
     * The courier this location belongs to.
     *
     * @return the courier
     */
    public Courier getCourier() {
        return courier;
    }

    /**
     * The kind of the location.
     *
     * @return the kind
     */
    public LocationKind getKind() {
        return kind;
    }

    /**
     * The identifier the courier knows this location by.
     *
     * @return the external id
     */
    public String getExternalId() {
        return externalId;
    }

    /**
     * The name of the location.
     *
     * @return the name
     */
    public String getName() {
        return name;
    }

    /**
     * The identifier of the parent location.
     *
     * @return the parent external id, or {@code null} for a city
     */
    public String getParentExternalId() {
        return parentExternalId;
    }

    /**
     * When the cache was written.
     *
     * @return the moment of the refresh
     */
    public Instant getRefreshedAt() {
        return refreshedAt;
    }

    /**
     * Sets the moment of the refresh, so a re-read of the cache can be written.
     *
     * @param refreshedAt the new moment
     */
    public void setRefreshedAt(Instant refreshedAt) {
        this.refreshedAt = refreshedAt;
    }

    /**
     * Turns the row into a candidate the {@link com.merqo.shipping.domain.AddressMatcher} can
     * score.
     *
     * @return the candidate without a score
     */
    public com.merqo.shipping.domain.LocationCandidate toCandidate() {
        return new com.merqo.shipping.domain.LocationCandidate(
                kind, externalId, name, parentExternalId, 0.0);
    }
}
