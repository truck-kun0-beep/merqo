package com.merqo.finance.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link AllocationRuleVersionEntity}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface AllocationRuleVersionRepository
        extends JpaRepository<AllocationRuleVersionEntity, UUID> {

    List<AllocationRuleVersionEntity> findAllByOrderByEffectiveMonthDescSeqDesc();

    List<AllocationRuleVersionEntity>
            findByEffectiveMonthLessThanEqualOrderByEffectiveMonthDescSeqDesc(
                    LocalDate effectiveMonth);
}
