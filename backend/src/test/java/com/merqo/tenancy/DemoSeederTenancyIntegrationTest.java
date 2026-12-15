package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies {@code DemoSeeder} seeds the entire demo dataset inside the demo business tenant and
 * populates {@code login_directory} and {@code integration_key_directory}.
 */
@SpringBootTest(properties = "merqo.demo-mode=true")
@ActiveProfiles("test")
@WithoutDefaultTenant
class DemoSeederTenancyIntegrationTest {

    @Autowired private BusinessRepository businessRepository;
    @Autowired private LoginDirectoryRepository loginDirectoryRepository;
    @Autowired private IntegrationKeyDirectoryRepository integrationKeyDirectoryRepository;

    @Test
    @DisplayName("DemoSeeder seeds demo business cleanly and populates pre-auth directory tables")
    void demoSeederRunsUnderDemoBusinessTenant() {
        Business demo = businessRepository.findFirstByDemoTrue().orElseThrow();
        assertEquals("demo", demo.getSlug());
        assertTrue(demo.isDemo());

        assertEquals(
                demo.getId(),
                loginDirectoryRepository
                        .findByIdentifierLower("owner")
                        .orElseThrow()
                        .getBusinessId());
        assertEquals(
                demo.getId(),
                loginDirectoryRepository
                        .findByIdentifierLower("demo.cashier")
                        .orElseThrow()
                        .getBusinessId());
        assertEquals(
                demo.getId(),
                integrationKeyDirectoryRepository
                        .findByKeyId("mk_demo_webshop")
                        .orElseThrow()
                        .getBusinessId());
    }
}
