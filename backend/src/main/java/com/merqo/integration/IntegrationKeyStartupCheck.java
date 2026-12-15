package com.merqo.integration;

import java.util.UUID;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import com.merqo.tenancy.Business;
import com.merqo.tenancy.BusinessRepository;
import com.merqo.tenancy.TenantContext;

/**
 * Verifies at startup that {@code INTEGRATION_SECRET_KEY} is configured whenever at least one
 * integration client already exists across active tenants.
 *
 * <p>Note: in {@code dev} and {@code test} profiles a safe default is supplied; in {@code prod}, a
 * deployment with no integration clients starts cleanly without setting the variable, and fails
 * fast with a clear message if clients exist without a key.
 */
@Component
public class IntegrationKeyStartupCheck implements ApplicationRunner {

    private final IntegrationClientRepository clientRepository;
    private final IntegrationProperties properties;
    private final BusinessRepository businessRepository;

    public IntegrationKeyStartupCheck(
            IntegrationClientRepository clientRepository,
            IntegrationProperties properties,
            BusinessRepository businessRepository) {
        this.clientRepository = clientRepository;
        this.properties = properties;
        this.businessRepository = businessRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.hasSecretKey()) {
            return;
        }
        for (Business business :
                businessRepository.findByStatusOrderByCreatedAtAsc(Business.Status.ACTIVE)) {
            long count = TenantContext.callWith(business.getId(), this::countForCurrentTenant);
            if (count > 0) {
                throw new IllegalStateException(
                        "INTEGRATION_SECRET_KEY must be set when integration clients exist.");
            }
        }
    }

    /** Fail-closed tenant count helper: returns 0 if no tenant is bound. */
    public long countForCurrentTenant() {
        UUID tenantId = TenantContext.get();
        if (tenantId == null) {
            return 0L;
        }
        return clientRepository.count();
    }
}
