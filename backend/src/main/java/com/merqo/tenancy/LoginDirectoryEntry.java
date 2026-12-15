package com.merqo.tenancy;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Global pre-authentication directory mapping a lowercase username or email to its {@code userId}
 * and {@code businessId} so login resolves the tenant before querying RLS-protected user tables.
 */
@Entity
@Table(name = "login_directory")
public class LoginDirectoryEntry {

    /** Whether the identifier row represents a username or an email address. */
    public enum Kind {
        USERNAME,
        EMAIL
    }

    @Id
    @Column(name = "identifier_lower", nullable = false, length = 190)
    private String identifierLower;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 20)
    private Kind kind;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "business_id", nullable = false)
    private UUID businessId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected LoginDirectoryEntry() {}

    public LoginDirectoryEntry(
            String identifier, Kind kind, UUID userId, UUID businessId, Instant createdAt) {
        this.identifierLower = identifier.trim().toLowerCase(Locale.ROOT);
        this.kind = kind;
        this.userId = userId;
        this.businessId = businessId;
        this.createdAt = createdAt;
    }

    public String getIdentifierLower() {
        return identifierLower;
    }

    public Kind getKind() {
        return kind;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getBusinessId() {
        return businessId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
