package com.merqo.finance.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import com.merqo.tenancy.TenantOwned;

/** Append-only monthly cost entry version protected by database trigger. */
@Entity
@Table(name = "cost_entry_versions")
public class CostEntryVersionEntity extends TenantOwned {

    @Id private UUID id;

    @Column(name = "location_id")
    private UUID locationId;

    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    @Column(name = "employee_id")
    private UUID employeeId;

    @Column(name = "month", nullable = false)
    private LocalDate month;

    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "set_by")
    private UUID setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "seq", nullable = false, insertable = false, updatable = false)
    private long seq;

    protected CostEntryVersionEntity() {}

    public CostEntryVersionEntity(
            UUID id,
            UUID locationId,
            UUID categoryId,
            UUID employeeId,
            LocalDate month,
            BigDecimal amount,
            String note,
            UUID setBy,
            Instant setAt) {
        this.id = id;
        this.locationId = locationId;
        this.categoryId = categoryId;
        this.employeeId = employeeId;
        this.month = month;
        this.amount = amount;
        this.note = note;
        this.setBy = setBy;
        this.setAt = setAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getLocationId() {
        return locationId;
    }

    public UUID getCategoryId() {
        return categoryId;
    }

    public UUID getEmployeeId() {
        return employeeId;
    }

    public LocalDate getMonth() {
        return month;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getNote() {
        return note;
    }

    public UUID getSetBy() {
        return setBy;
    }

    public Instant getSetAt() {
        return setAt;
    }

    public long getSeq() {
        return seq;
    }
}
