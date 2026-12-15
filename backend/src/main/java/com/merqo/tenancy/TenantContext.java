package com.merqo.tenancy;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Thread-bound holder for the current request/job tenant {@code business_id}. Must always be
 * cleared in a {@code finally} block (use {@link #runWith} / {@link #callWith} wherever practical).
 */
public final class TenantContext {

    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private TenantContext() {}

    /** Returns the active business id on the current thread, or {@code null} when unset. */
    public static UUID get() {
        return CURRENT.get();
    }

    /** Returns the active business id if set. */
    public static Optional<UUID> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    /** Returns the active business id or throws {@link IllegalStateException} if unset. */
    public static UUID require() {
        UUID id = CURRENT.get();
        if (id == null) {
            throw new IllegalStateException("No tenant businessId is set in TenantContext.");
        }
        return id;
    }

    /** Sets the active business id on the current thread (clears when {@code null}). */
    public static void set(UUID businessId) {
        if (businessId == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(businessId);
        }
    }

    /** Clears the active business id on the current thread. */
    public static void clear() {
        CURRENT.remove();
    }

    /**
     * Executes {@code action} with {@code businessId} bound and restores prior state afterwards.
     */
    public static void runWith(UUID businessId, Runnable action) {
        UUID previous = CURRENT.get();
        set(businessId);
        try {
            action.run();
        } finally {
            set(previous);
        }
    }

    /**
     * Executes {@code action} with {@code businessId} bound and restores prior state afterwards.
     */
    public static <T> T callWith(UUID businessId, Supplier<T> action) {
        UUID previous = CURRENT.get();
        set(businessId);
        try {
            return action.get();
        } finally {
            set(previous);
        }
    }
}
