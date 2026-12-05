package com.merqo.finance.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for {@link CostCategoryEntity}. */
public interface CostCategoryRepository extends JpaRepository<CostCategoryEntity, UUID> {

    List<CostCategoryEntity> findAllByOrderBySortOrderAscLabelAsc();

    List<CostCategoryEntity> findByIsActiveTrueOrderBySortOrderAscLabelAsc();

    Optional<CostCategoryEntity> findByCodeIgnoreCase(String code);

    boolean existsByCodeIgnoreCase(String code);
}
