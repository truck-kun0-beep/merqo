package com.merqo.finance.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/** Append-only owner capital investment or withdrawal entry protected by database trigger. */
@Entity
@Table(name = "capital_entries")
public class CapitalEntryEntity extends TenantOwned {

    @Id private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 20)
    private CapitalEntryType entryType;

    @Column(name = "amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "entry_date", nullable = false)
    private LocalDate entryDate;

    @Column(name = "note", nullable = false, columnDefinition = "text")
    private String note;

    @Column(name = "set_by")
    private UUID setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    protected CapitalEntryEntity() {}

    public CapitalEntryEntity(
            UUID id,
            CapitalEntryType entryType,
            BigDecimal amount,
            LocalDate entryDate,
            String note,
            UUID setBy,
            Instant setAt) {
        this.id = id;
        this.entryType = entryType;
        this.amount = amount;
        this.entryDate = entryDate;
        this.note = note;
        this.setBy = setBy;
        this.setAt = setAt;
    }

    public UUID getId() {
        return id;
    }

    public CapitalEntryType getEntryType() {
        return entryType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getEntryDate() {
        return entryDate;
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
}
