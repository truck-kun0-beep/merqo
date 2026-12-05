package com.merqo.finance.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Append-only repository for {@link CapitalEntryEntity}.
 *
 * <p><b>No update or delete methods are declared.</b>
 */
public interface CapitalEntryRepository extends JpaRepository<CapitalEntryEntity, UUID> {

    List<CapitalEntryEntity> findAllByOrderByEntryDateDescSetAtDesc();
}
