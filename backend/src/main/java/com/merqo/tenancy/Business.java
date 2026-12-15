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
 * Platform tenant registry entity ({@code businesses} table). Not subject to RLS; each tenant-owned
 * record references {@code businesses(id)}.
 */
@Entity
@Table(name = "businesses")
public class Business {

    /** Lifecycle status of a tenant business. */
    public enum Status {
        ACTIVE,
        SUSPENDED
    }

    @Id private UUID id;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "slug", nullable = false, length = 40)
    private String slug;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    @Column(name = "plan_code", nullable = false, length = 30)
    private String planCode = "TRIAL";

    @Column(name = "trial_ends_at")
    private Instant trialEndsAt;

    @Column(name = "is_demo", nullable = false)
    private boolean demo;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Business() {}

    /**
     * Creates an active business record.
     *
     * @param id business UUID
     * @param name display name
     * @param slug lowercase slug (3..40 chars, {@code [a-z0-9-]+})
     * @param planCode plan identifier (default {@code TRIAL})
     * @param demo whether this is the demo business
     * @param createdAt creation timestamp in UTC
     */
    public Business(
            UUID id, String name, String slug, String planCode, boolean demo, Instant createdAt) {
        String normalizedSlug = normalizeSlug(slug);
        this.id = id;
        this.name = name == null ? "" : name.trim();
        this.slug = normalizedSlug;
        this.status = Status.ACTIVE;
        this.planCode = planCode == null || planCode.isBlank() ? "TRIAL" : planCode.trim();
        this.demo = demo;
        this.createdAt = createdAt;
    }

    /** Validates and normalizes a business slug (lowercase, 3 to 40 chars, {@code [a-z0-9-]}). */
    public static String normalizeSlug(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!s.matches("^[a-z0-9-]{3,40}$")) {
            throw new IllegalArgumentException(
                    "Business slug must be 3 to 40 lowercase letters, digits, or hyphens.");
        }
        return s;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String slug) {
        this.slug = normalizeSlug(slug);
    }

    public Status getStatus() {
        return status;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public String getPlanCode() {
        return planCode;
    }

    public void setPlanCode(String planCode) {
        this.planCode = planCode;
    }

    public Instant getTrialEndsAt() {
        return trialEndsAt;
    }

    public void setTrialEndsAt(Instant trialEndsAt) {
        this.trialEndsAt = trialEndsAt;
    }

    public boolean isDemo() {
        return demo;
    }

    public void setDemo(boolean demo) {
        this.demo = demo;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
