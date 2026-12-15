package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = "merqo.demo-mode=false")
@ActiveProfiles("test")
@WithoutDefaultTenant
class DatabaseRoleGuardIntegrationTest {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TenantTestSupport tenantTestSupport;

    @Test
    @DisplayName(
            "runtime app connection uses non-bypass merqo_app role and role guard rejects superuser/owner connections")
    void roleGuardEnforcesNonPrivilegedRoleAndV19TablesExist() throws Exception {
        // 1. Live app DataSource passes role guard
        DatabaseRoleGuard.verify(dataSource);
        String currentRole = jdbcTemplate.queryForObject("SELECT current_user", String.class);
        assertEquals("merqo_app", currentRole);

        // 2. Superuser / owner role (FLYWAY_USER) is rejected by guard
        String url =
                envOrDefault("TEST_DATABASE_URL", "jdbc:postgresql://localhost:5432/merqo_test");
        String flywayUser =
                envOrDefault("TEST_FLYWAY_USER", envOrDefault("FLYWAY_USER", "postgres"));
        String flywayPass =
                envOrDefault("TEST_FLYWAY_PASSWORD", envOrDefault("FLYWAY_PASSWORD", "postgres"));

        try (Connection superConn = DriverManager.getConnection(url, flywayUser, flywayPass)) {
            IllegalStateException ex =
                    assertThrows(
                            IllegalStateException.class,
                            () ->
                                    DatabaseRoleGuard.verify(
                                            new SingleConnectionDataSource(superConn, true)));
            assertTrue(
                    ex.getMessage().contains("superuser")
                            || ex.getMessage().contains("BYPASSRLS")
                            || ex.getMessage().contains("owns tenant table"));

            // Non-superuser role WITH BYPASSRLS is also rejected
            try (Statement st = superConn.createStatement()) {
                st.execute(
                        "DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'merqo_bad_bypass') THEN "
                                + "CREATE ROLE merqo_bad_bypass WITH LOGIN PASSWORD 'badpass' NOSUPERUSER BYPASSRLS; "
                                + "ELSE ALTER ROLE merqo_bad_bypass WITH LOGIN PASSWORD 'badpass' NOSUPERUSER BYPASSRLS; END IF; END $$;");
            }
            try (Connection bypassConn =
                    DriverManager.getConnection(url, "merqo_bad_bypass", "badpass")) {
                IllegalStateException bypassEx =
                        assertThrows(
                                IllegalStateException.class,
                                () ->
                                        DatabaseRoleGuard.verify(
                                                new SingleConnectionDataSource(bypassConn, true)));
                assertTrue(bypassEx.getMessage().contains("BYPASSRLS"));
            } finally {
                try (Statement st = superConn.createStatement()) {
                    st.execute("DROP ROLE IF EXISTS merqo_bad_bypass");
                }
            }
        }

        // 3. V19 tables and TenantTestSupport work cleanly under merqo_app
        Integer v19Count =
                jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM information_schema.tables "
                                + "WHERE table_schema = current_schema() "
                                + "AND table_name IN ('businesses', 'login_directory', 'integration_key_directory', 'business_counters')",
                        Integer.class);
        assertEquals(4, v19Count);

        Business second = tenantTestSupport.createBusiness("Alpha Shop");
        assertTrue(second.getSlug().startsWith("alpha-shop-"));
        assertEquals(Business.Status.ACTIVE, second.getStatus());
    }

    private static String envOrDefault(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
