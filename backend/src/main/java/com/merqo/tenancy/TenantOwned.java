package com.merqo.tenancy;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;

/**
 * Mapped superclass for every tenant-owned JPA entity.
 *
 * <p>Automatically assigns {@code business_id} from {@link TenantContext#require()} before persist
 * and rejects any persist/update when no tenant is bound or when an entity's {@code businessId}
 * disagrees with the active tenant context.
 */
@MappedSuperclass
public abstract class TenantOwned {

    @Column(name = "business_id", nullable = false, updatable = false)
    private UUID businessId;

    protected TenantOwned() {}

    /**
     * Returns the owning business identifier (populated on persist or load).
     *
     * @return the tenant business id, or {@code null} on a transient unsaved instance
     */
    public UUID getBusinessId() {
        return businessId;
    }

    @PrePersist
    void assignTenantBusinessIdOnPersist() {
        UUID activeBusinessId = TenantContext.require();
        if (this.businessId == null) {
            this.businessId = activeBusinessId;
        } else if (!this.businessId.equals(activeBusinessId)) {
            throw new IllegalStateException(
                    "Refusing to persist entity for business "
                            + this.businessId
                            + " while TenantContext is "
                            + activeBusinessId);
        }
    }

    @PreUpdate
    void verifyTenantBusinessIdOnUpdate() {
        UUID activeBusinessId = TenantContext.require();
        if (this.businessId != null && !this.businessId.equals(activeBusinessId)) {
            throw new IllegalStateException(
                    "Refusing to update entity belonging to business "
                            + this.businessId
                            + " while TenantContext is "
                            + activeBusinessId);
        }
    }
}
