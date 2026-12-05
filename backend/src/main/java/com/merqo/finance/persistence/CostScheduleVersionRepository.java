package com.merqo.finance.persistence;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link CostScheduleVersionEntity}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface CostScheduleVersionRepository
        extends JpaRepository<CostScheduleVersionEntity, UUID> {

    List<CostScheduleVersionEntity> findByEffectiveMonthLessThanEqualOrderBySeqAsc(
            LocalDate maxEffectiveMonth);

    List<CostScheduleVersionEntity> findByCategoryIdOrderBySeqDesc(UUID categoryId);

    List<CostScheduleVersionEntity> findAllByOrderBySeqDesc();

    List<CostScheduleVersionEntity> findByLocationIdOrderBySeqDesc(UUID locationId);

    List<CostScheduleVersionEntity> findByLocationIdIsNullOrderBySeqDesc();

    List<CostScheduleVersionEntity> findByLocationIdAndCategoryIdOrderBySeqDesc(
            UUID locationId, UUID categoryId);

    List<CostScheduleVersionEntity> findByLocationIdIsNullAndCategoryIdOrderBySeqDesc(
            UUID categoryId);
}
