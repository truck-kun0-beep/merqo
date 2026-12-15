package com.merqo.tenancy;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/** Repository for pre-auth {@link IntegrationKeyDirectoryEntry} lookups. */
public interface IntegrationKeyDirectoryRepository
        extends JpaRepository<IntegrationKeyDirectoryEntry, String> {

    Optional<IntegrationKeyDirectoryEntry> findByKeyId(String keyId);

    void deleteByClientId(UUID clientId);
}
