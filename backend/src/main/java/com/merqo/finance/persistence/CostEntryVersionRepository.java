package com.merqo.finance.persistence;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link CostEntryVersionEntity}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface CostEntryVersionRepository extends JpaRepository<CostEntryVersionEntity, UUID> {

    List<CostEntryVersionEntity> findByMonthOrderBySeqAsc(LocalDate month);

    List<CostEntryVersionEntity> findByMonthInOrderBySeqAsc(Collection<LocalDate> months);

    List<CostEntryVersionEntity> findByCategoryIdOrderBySeqDesc(UUID categoryId);

    List<CostEntryVersionEntity> findAllByOrderBySeqDesc();

    List<CostEntryVersionEntity> findByLocationIdOrderBySeqDesc(UUID locationId);

    List<CostEntryVersionEntity> findByLocationIdIsNullOrderBySeqDesc();

    List<CostEntryVersionEntity> findByLocationIdAndCategoryIdOrderBySeqDesc(
            UUID locationId, UUID categoryId);

    List<CostEntryVersionEntity> findByLocationIdIsNullAndCategoryIdOrderBySeqDesc(UUID categoryId);
}
