package com.merqo.tenancy;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Shared helper for creating isolated test {@link Business} tenants and binding context. */
@Component
public class TenantTestSupport {

    @Autowired private BusinessRepository businessRepository;

    /**
     * Creates and persists an active test business with a unique valid slug.
     *
     * @param namePrefix display prefix (short slug fragment derived automatically)
     * @return persisted {@link Business}
     */
    public Business createBusiness(String namePrefix) {
        String shortId = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String slugPrefix =
                (namePrefix == null ? "biz" : namePrefix)
                        .toLowerCase()
                        .replaceAll("[^a-z0-9]+", "-")
                        .replaceAll("^-+|-+$", "");
        if (slugPrefix.isEmpty()) {
            slugPrefix = "biz";
        }
        if (slugPrefix.length() > 30) {
            slugPrefix = slugPrefix.substring(0, 30);
        }
        String slug = slugPrefix + "-" + shortId;
        Business business =
                new Business(
                        UUID.randomUUID(),
                        (namePrefix == null ? "Test Business" : namePrefix) + " " + shortId,
                        slug,
                        "TRIAL",
                        false,
                        Instant.now());
        return businessRepository.saveAndFlush(business);
    }

    public static void withTenant(UUID businessId, Runnable action) {
        TenantContext.runWith(businessId, action);
    }

    public static void withTenant(Business business, Runnable action) {
        TenantContext.runWith(business.getId(), action);
    }

    public static <T> T callWithTenant(UUID businessId, Supplier<T> action) {
        return TenantContext.callWith(businessId, action);
    }

    public static <T> T callWithTenant(Business business, Supplier<T> action) {
        return TenantContext.callWith(business.getId(), action);
    }
}
