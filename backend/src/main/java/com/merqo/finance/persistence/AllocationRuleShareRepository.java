package com.merqo.finance.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link AllocationRuleShareEntity}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface AllocationRuleShareRepository
        extends JpaRepository<AllocationRuleShareEntity, UUID> {

    List<AllocationRuleShareEntity> findByRuleId(UUID ruleId);

    List<AllocationRuleShareEntity> findByRuleIdIn(Collection<UUID> ruleIds);
}
