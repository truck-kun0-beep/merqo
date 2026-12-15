package com.merqo.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Clock;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.merqo.common.web.HealthController;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Phase 9-lite Slice A Item 6 test: verifies Hikari pool recovery configuration for free hosting
 * (maxLifetime <= 240s, keepalive > 0, short connect/validation timeouts), proves recovery after a
 * live PostgreSQL connection drop via {@code pg_terminate_backend}, and confirms {@code
 * /health/ping} reports {@code DOWN} while unreachable then recovers to {@code UP}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DbRecoveryAndHealthIntegrationTest {

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MockMvc mockMvc;
    @Autowired private Clock clock;

    @Test
    @DisplayName(
            "6a. Hikari pool is tuned below Supabase idle limits and recovers cleanly after pg_terminate_backend")
    void poolRecoversCleanlyAfterTerminatedBackendConnections() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertTrue(
                hikari.getMaxLifetime() > 0 && hikari.getMaxLifetime() <= 240_000L,
                "maxLifetime should sit below host idle cut-off");
        assertTrue(hikari.getKeepaliveTime() > 0L, "keepaliveTime should be configured");
        assertTrue(hikari.getConnectionTimeout() <= 5_000L, "connectionTimeout should fail fast");
        assertTrue(hikari.getValidationTimeout() <= 2_000L, "validationTimeout should be short");

        // Warm pool with one query
        assertEquals(1, jdbcTemplate.queryForObject("SELECT 1", Integer.class));

        // Open a second independent JDBC connection (as migration/admin role) and terminate app
        // pool backends
        String url =
                envOrDefault("TEST_DATABASE_URL", "jdbc:postgresql://localhost:5432/merqo_test");
        String user = envOrDefault("TEST_FLYWAY_USER", envOrDefault("FLYWAY_USER", "postgres"));
        String pass =
                envOrDefault("TEST_FLYWAY_PASSWORD", envOrDefault("FLYWAY_PASSWORD", "postgres"));
        try (Connection killer = DriverManager.getConnection(url, user, pass);
                Statement stmt = killer.createStatement()) {
            stmt.execute(
                    "SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
                            + "WHERE datname = current_database() AND pid <> pg_backend_pid()");
        }

        // Next HTTP request through /api/v1/health/ping recovers automatically via Hikari
        // validation
        mockMvc.perform(get("/api/v1/health/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.pong").value(true))
                .andExpect(jsonPath("$.database.status").value("UP"));
    }

    @Test
    @DisplayName(
            "6b. /health/ping reports DOWN during database outage and recovers to UP afterward")
    @SuppressWarnings("unchecked")
    void healthPingReportsDownWhileUnreachableThenRecovers() {
        final boolean[] simulateOutage = {true};
        JdbcTemplate toggleableTemplate =
                new JdbcTemplate(dataSource) {
                    @Override
                    public <T> T queryForObject(String sql, Class<T> requiredType) {
                        if (simulateOutage[0]) {
                            throw new CannotGetJdbcConnectionException("Simulated Supabase pause");
                        }
                        return super.queryForObject(sql, requiredType);
                    }
                };

        HealthController probeController = new HealthController(toggleableTemplate, clock);

        Map<String, Object> downPayload = probeController.ping();
        assertEquals("DOWN", downPayload.get("status"));
        assertFalse((Boolean) downPayload.get("pong"));
        Map<String, Object> downDb = (Map<String, Object>) downPayload.get("database");
        assertEquals("DOWN", downDb.get("status"));

        // Restore connectivity -> recovers cleanly with zero restart
        simulateOutage[0] = false;
        Map<String, Object> recoveredPayload = probeController.ping();
        assertEquals("UP", recoveredPayload.get("status"));
        assertTrue((Boolean) recoveredPayload.get("pong"));
        Map<String, Object> upDb = (Map<String, Object>) recoveredPayload.get("database");
        assertEquals("UP", upDb.get("status"));
    }

    private static String envOrDefault(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
