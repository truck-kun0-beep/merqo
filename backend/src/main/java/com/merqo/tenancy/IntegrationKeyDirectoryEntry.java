package com.merqo.tenancy;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Global pre-authentication directory mapping an integration HMAC {@code key_id} to its {@code
 * clientId} and {@code businessId} so webhook authentication resolves the tenant before loading
 * RLS-protected client secrets.
 */
@Entity
@Table(name = "integration_key_directory")
public class IntegrationKeyDirectoryEntry {

    @Id
    @Column(name = "key_id", nullable = false, length = 64)
    private String keyId;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "business_id", nullable = false)
    private UUID businessId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected IntegrationKeyDirectoryEntry() {}

    public IntegrationKeyDirectoryEntry(
            String keyId, UUID clientId, UUID businessId, Instant createdAt) {
        this.keyId = keyId;
        this.clientId = clientId;
        this.businessId = businessId;
        this.createdAt = createdAt;
    }

    public String getKeyId() {
        return keyId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public UUID getBusinessId() {
        return businessId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
