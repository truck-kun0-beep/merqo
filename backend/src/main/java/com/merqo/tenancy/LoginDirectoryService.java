package com.merqo.tenancy;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.common.error.ConflictException;
import com.merqo.tenancy.LoginDirectoryEntry.Kind;
import com.merqo.user.AppUser;

/**
 * Maintains the platform {@code login_directory} table in sync with {@code app_users} so login
 * resolves usernames and email addresses across all tenants without bypassing RLS.
 */
@Service
public class LoginDirectoryService {

    private final LoginDirectoryRepository repository;

    public LoginDirectoryService(LoginDirectoryRepository repository) {
        this.repository = repository;
    }

    /**
     * Resolves a raw username or email identifier before tenant context is established.
     *
     * @param identifier username or email input
     * @return directory entry mapping to userId and businessId, if present
     */
    @Transactional(readOnly = true)
    public Optional<LoginDirectoryEntry> lookup(String identifier) {
        String normalized = normalize(identifier);
        if (normalized == null) {
            return Optional.empty();
        }
        return repository.findByIdentifierLower(normalized);
    }

    /**
     * Verifies username and optional email are globally unused across all businesses.
     *
     * @param username normalized username
     * @param email normalized email, or {@code null}
     */
    public void assertAvailable(String username, String email) {
        String normalizedUsername = normalize(username);
        if (normalizedUsername != null && repository.existsById(normalizedUsername)) {
            throw new ConflictException("DUPLICATE_VALUE", "This username is already taken.");
        }
        String normalizedEmail = normalize(email);
        if (normalizedEmail != null && repository.existsById(normalizedEmail)) {
            throw new ConflictException("DUPLICATE_VALUE", "This email address is already taken.");
        }
    }

    /**
     * Registers (or ensures) the login directory entries for a user inside the active transaction.
     *
     * @param user persisted or being-persisted user
     * @param businessId owning business id
     * @param now timestamp
     */
    @Transactional
    public void register(AppUser user, UUID businessId, Instant now) {
        upsert(user.getUsername(), Kind.USERNAME, user.getId(), businessId, now);
        String email = normalize(user.getEmail());
        if (email != null) {
            upsert(email, Kind.EMAIL, user.getId(), businessId, now);
        }
    }

    /**
     * Updates a user's email mapping in {@code login_directory} inside the active transaction.
     *
     * @param userId user id
     * @param businessId owning business id
     * @param oldEmail prior email, may be {@code null}
     * @param newEmail updated email, may be {@code null}
     * @param now timestamp
     */
    @Transactional
    public void updateEmail(
            UUID userId, UUID businessId, String oldEmail, String newEmail, Instant now) {
        String normalizedOld = normalize(oldEmail);
        String normalizedNew = normalize(newEmail);
        if (normalizedOld != null && !normalizedOld.equals(normalizedNew)) {
            repository
                    .findByIdentifierLower(normalizedOld)
                    .filter(entry -> entry.getUserId().equals(userId))
                    .ifPresent(repository::delete);
        }
        if (normalizedNew != null && !normalizedNew.equals(normalizedOld)) {
            Optional<LoginDirectoryEntry> existing =
                    repository.findByIdentifierLower(normalizedNew);
            if (existing.isPresent() && !existing.get().getUserId().equals(userId)) {
                throw new ConflictException(
                        "DUPLICATE_VALUE", "This email address is already taken.");
            }
            if (existing.isEmpty()) {
                repository.save(
                        new LoginDirectoryEntry(
                                normalizedNew, Kind.EMAIL, userId, businessId, now));
            }
        }
    }

    private void upsert(String identifier, Kind kind, UUID userId, UUID businessId, Instant now) {
        String normalized = normalize(identifier);
        if (normalized == null) {
            return;
        }
        Optional<LoginDirectoryEntry> existing = repository.findByIdentifierLower(normalized);
        if (existing.isPresent()) {
            LoginDirectoryEntry entry = existing.get();
            if (!entry.getUserId().equals(userId) || !entry.getBusinessId().equals(businessId)) {
                String message =
                        kind == Kind.EMAIL
                                ? "This email address is already taken."
                                : "This username is already taken.";
                throw new ConflictException("DUPLICATE_VALUE", message);
            }
            return;
        }
        repository.save(new LoginDirectoryEntry(normalized, kind, userId, businessId, now));
    }

    public static String normalize(String identifier) {
        if (identifier == null) {
            return null;
        }
        String trimmed = identifier.trim().toLowerCase(Locale.ROOT);
        return trimmed.isEmpty() ? null : trimmed;
    }
}
