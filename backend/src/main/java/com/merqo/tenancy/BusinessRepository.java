package com.merqo.tenancy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for the platform {@link Business} registry. */
public interface BusinessRepository extends JpaRepository<Business, UUID> {

    Optional<Business> findBySlugIgnoreCase(String slug);

    Optional<Business> findFirstByDemoTrue();

    List<Business> findByStatusOrderByCreatedAtAsc(Business.Status status);
}
