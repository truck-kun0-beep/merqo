package com.merqo.finance.persistence;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import com.merqo.finance.domain.AllocationMethod;
import com.merqo.tenancy.TenantOwned;

/** Append-only versioned central overhead allocation rule protected by database trigger. */
@Entity
@Table(name = "allocation_rule_versions")
public class AllocationRuleVersionEntity extends TenantOwned {

    @Id private UUID id;

    @Column(name = "effective_month", nullable = false)
    private LocalDate effectiveMonth;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, length = 30)
    private AllocationMethod method;

    @Column(name = "note", columnDefinition = "text")
    private String note;

    @Column(name = "set_by")
    private UUID setBy;

    @Column(name = "set_at", nullable = false)
    private Instant setAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "seq", nullable = false, insertable = false, updatable = false)
    private long seq;

    protected AllocationRuleVersionEntity() {}

    public AllocationRuleVersionEntity(
            UUID id,
            LocalDate effectiveMonth,
            AllocationMethod method,
            String note,
            UUID setBy,
            Instant setAt) {
        this.id = id;
        this.effectiveMonth = effectiveMonth;
        this.method = method;
        this.note = note;
        this.setBy = setBy;
        this.setAt = setAt;
    }

    public UUID getId() {
        return id;
    }

    public LocalDate getEffectiveMonth() {
        return effectiveMonth;
    }

    public AllocationMethod getMethod() {
        return method;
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
