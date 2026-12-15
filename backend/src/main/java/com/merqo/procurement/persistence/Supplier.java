package com.merqo.procurement.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/**
 * Mutable supplier master profile entity.
 *
 * <p>Responsibility: map the {@code suppliers} table; deactivated via {@code active = false} and
 * never deleted. Contact fields ({@code phone}, {@code whatsappNumber}, {@code address}) must never
 * be written to application logs.
 *
 * <p>OOP concept: <b>Encapsulation</b> â€” updates happen through controlled domain/entity setters
 * rather than arbitrary field mutation.
 */
@Entity
@Table(name = "suppliers")
public class Supplier extends TenantOwned {

    @Id private UUID id;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "business_name", length = 200)
    private String businessName;

    @Column(name = "contact_name", length = 160)
    private String contactName;

    @Column(name = "phone", length = 40)
    private String phone;

    @Column(name = "whatsapp_number", length = 40)
    private String whatsappNumber;

    @Column(name = "email", length = 160)
    private String email;

    @Column(name = "address", columnDefinition = "text")
    private String address;

    @Column(name = "notes", columnDefinition = "text")
    private String notes;

    @Column(name = "payment_terms_days")
    private Integer paymentTermsDays;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "demo_key", length = 60)
    private String demoKey;

    @Column(name = "created_by")
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Supplier() {}

    public Supplier(
            UUID id,
            String name,
            String businessName,
            String contactName,
            String phone,
            String whatsappNumber,
            String email,
            String address,
            String notes,
            Integer paymentTermsDays,
            UUID createdBy,
            Instant now) {
        this.id = id;
        this.name = name;
        this.businessName = businessName;
        this.contactName = contactName;
        this.phone = phone;
        this.whatsappNumber = whatsappNumber;
        this.email = email;
        this.address = address;
        this.notes = notes;
        this.paymentTermsDays = paymentTermsDays;
        this.active = true;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getBusinessName() {
        return businessName;
    }

    public String getContactName() {
        return contactName;
    }

    public String getPhone() {
        return phone;
    }

    public String getWhatsappNumber() {
        return whatsappNumber;
    }

    public String getEmail() {
        return email;
    }

    public String getAddress() {
        return address;
    }

    public String getNotes() {
        return notes;
    }

    public Integer getPaymentTermsDays() {
        return paymentTermsDays;
    }

    public boolean isActive() {
        return active;
    }

    public String getDemoKey() {
        return demoKey;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateProfile(
            String name,
            String businessName,
            String contactName,
            String phone,
            String whatsappNumber,
            String email,
            String address,
            String notes,
            Integer paymentTermsDays,
            Instant updatedAt) {
        this.name = name;
        this.businessName = businessName;
        this.contactName = contactName;
        this.phone = phone;
        this.whatsappNumber = whatsappNumber;
        this.email = email;
        this.address = address;
        this.notes = notes;
        this.paymentTermsDays = paymentTermsDays;
        this.updatedAt = updatedAt;
    }

    public void setActive(boolean active, Instant updatedAt) {
        this.active = active;
        this.updatedAt = updatedAt;
    }

    public void setDemoKey(String demoKey) {
        this.demoKey = demoKey;
    }
}
