package com.merqo.tenancy;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for pre-auth {@link LoginDirectoryEntry} lookups. */
public interface LoginDirectoryRepository extends JpaRepository<LoginDirectoryEntry, String> {

    Optional<LoginDirectoryEntry> findByIdentifierLower(String identifierLower);

    void deleteByUserId(UUID userId);

    void deleteByBusinessIdAndUserId(UUID businessId, UUID userId);
}
