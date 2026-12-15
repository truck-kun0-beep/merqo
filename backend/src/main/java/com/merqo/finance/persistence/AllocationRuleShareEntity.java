package com.merqo.finance.persistence;

import java.math.BigDecimal;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.merqo.tenancy.TenantOwned;

/** Append-only percentage share belonging to one {@link AllocationRuleVersionEntity}. */
@Entity
@Table(name = "allocation_rule_shares")
public class AllocationRuleShareEntity extends TenantOwned {

    @Id private UUID id;

    @Column(name = "rule_id", nullable = false)
    private UUID ruleId;

    @Column(name = "location_id", nullable = false)
    private UUID locationId;

    @Column(name = "percent", nullable = false, precision = 5, scale = 2)
    private BigDecimal percent;

    protected AllocationRuleShareEntity() {}

    public AllocationRuleShareEntity(UUID id, UUID ruleId, UUID locationId, BigDecimal percent) {
        this.id = id;
        this.ruleId = ruleId;
        this.locationId = locationId;
        this.percent = percent;
    }

    public UUID getId() {
        return id;
    }

    public UUID getRuleId() {
        return ruleId;
    }

    public UUID getLocationId() {
        return locationId;
    }

    public BigDecimal getPercent() {
        return percent;
    }
}
