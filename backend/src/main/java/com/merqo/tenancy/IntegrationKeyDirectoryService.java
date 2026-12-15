package com.merqo.tenancy;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Maintains the platform {@code integration_key_directory} table so HMAC requests resolve their
 * {@code businessId} before hitting RLS-protected tables.
 */
@Service
public class IntegrationKeyDirectoryService {

    private final IntegrationKeyDirectoryRepository repository;

    public IntegrationKeyDirectoryService(IntegrationKeyDirectoryRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Optional<IntegrationKeyDirectoryEntry> lookup(String keyId) {
        if (keyId == null || keyId.isBlank()) {
            return Optional.empty();
        }
        return repository.findByKeyId(keyId.trim());
    }

    @Transactional
    public void register(String keyId, UUID clientId, UUID businessId, Instant now) {
        Optional<IntegrationKeyDirectoryEntry> existing = repository.findByKeyId(keyId);
        if (existing.isPresent()) {
            IntegrationKeyDirectoryEntry entry = existing.get();
            if (entry.getClientId().equals(clientId) && entry.getBusinessId().equals(businessId)) {
                return;
            }
            throw new IllegalStateException("Duplicate integration keyId in directory: " + keyId);
        }
        repository.save(new IntegrationKeyDirectoryEntry(keyId, clientId, businessId, now));
    }
}
