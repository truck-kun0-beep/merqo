package com.merqo.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.annotation.DirtiesContext.ClassMode;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccountType;
import com.merqo.auth.OwnerBootstrapService;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Verifies booting against a completely fresh empty schema with {@code DEMO_MODE=false} and {@code
 * INITIAL_OWNER_*} configured creates exactly one owner, keeps demo endpoints disabled (404),
 * reports {@code demoMode: false} without leaking {@code businessName}, and allows owner login.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
class FreshRealModeBootstrapIntegrationTest {

    private static final String SCHEMA = "real_mode_bootstrap_test";
    private static final String OWNER_USER = "realowner";
    private static final String OWNER_EMAIL = "owner@monoform.test";
    private static final String OWNER_PASS = "StrongRealPass123!";

    @Autowired private MockMvc mockMvc;
    @Autowired private AppUserRepository userRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private OwnerBootstrapService ownerBootstrapService;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void isolatedEmptySchemaProperties(DynamicPropertyRegistry registry) throws Exception {
        String baseUrl =
                envOrDefault("TEST_DATABASE_URL", "jdbc:postgresql://localhost:5432/merqo_test");
        String user = envOrDefault("TEST_FLYWAY_USER", envOrDefault("FLYWAY_USER", "postgres"));
        String pass =
                envOrDefault("TEST_FLYWAY_PASSWORD", envOrDefault("FLYWAY_PASSWORD", "postgres"));

        try (Connection conn = DriverManager.getConnection(baseUrl, user, pass);
                Statement stmt = conn.createStatement()) {
            stmt.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
            stmt.execute("CREATE SCHEMA " + SCHEMA);
            stmt.execute(
                    "DO $$ BEGIN IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'merqo_app') "
                            + "THEN GRANT USAGE ON SCHEMA "
                            + SCHEMA
                            + " TO merqo_app; END IF; END $$;");
        }

        String schemaUrl =
                baseUrl + (baseUrl.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA;
        registry.add("spring.datasource.url", () -> schemaUrl);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> SCHEMA);
        registry.add("merqo.demo-mode", () -> "false");
        registry.add("merqo.payment-mode", () -> "manual");
        registry.add("merqo.courier-mode", () -> "mock");
        registry.add("merqo.initial-owner-username", () -> OWNER_USER);
        registry.add("merqo.initial-owner-email", () -> OWNER_EMAIL);
        registry.add("merqo.initial-owner-password", () -> OWNER_PASS);
    }

    @AfterAll
    static void dropIsolatedSchema() throws Exception {
        String baseUrl =
                envOrDefault("TEST_DATABASE_URL", "jdbc:postgresql://localhost:5432/merqo_test");
        String user = envOrDefault("TEST_FLYWAY_USER", envOrDefault("FLYWAY_USER", "postgres"));
        String pass =
                envOrDefault("TEST_FLYWAY_PASSWORD", envOrDefault("FLYWAY_PASSWORD", "postgres"));
        try (Connection conn = DriverManager.getConnection(baseUrl, user, pass);
                Statement stmt = conn.createStatement()) {
            stmt.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    @DisplayName(
            "fresh empty database with DEMO_MODE=false and INITIAL_OWNER_* creates one owner, disables demo, and supports login")
    void freshEmptyDatabaseBootstrapsRealOwnerCleanly() throws Exception {
        // 1. Fresh DB has zero demo locations and exactly 1 user (the bootstrapped real owner)
        assertEquals(
                0, locationRepository.count(), "No demo locations on a fresh DEMO_MODE=false DB");
        assertEquals(1, userRepository.count(), "Only the initial owner account should exist");
        assertEquals(1, userRepository.countByAccountType(AccountType.OWNER));

        AppUser owner = userRepository.findFirstByAccountType(AccountType.OWNER).orElseThrow();
        assertEquals(OWNER_USER, owner.getUsername());
        assertEquals(OWNER_EMAIL, owner.getEmail());
        assertFalse(owner.isDemo());
        assertTrue(owner.isMustChangePassword());

        // 2. GET /auth/status reports demoMode: false, setupRequired: false, and omits businessName
        String statusBody =
                mockMvc.perform(get("/api/v1/auth/status"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.demoMode").value(false))
                        .andExpect(jsonPath("$.setupRequired").value(false))
                        .andExpect(jsonPath("$.paymentMode").value("manual"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode statusJson = objectMapper.readTree(statusBody);
        assertFalse(statusJson.has("businessName"));

        // 3. GET /demo/accounts returns 404 when DEMO_MODE=false
        mockMvc.perform(get("/api/v1/demo/accounts"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"));

        // 4. Owner can sign in cleanly and receives session cookie + businessName on /auth/me
        MvcResult loginRes =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + OWNER_USER
                                                        + "\",\"password\":\""
                                                        + OWNER_PASS
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.username").value(OWNER_USER))
                        .andExpect(jsonPath("$.accountType").value("OWNER"))
                        .andExpect(jsonPath("$.mustChangePassword").value(true))
                        .andExpect(jsonPath("$.businessName").exists())
                        .andReturn();
        Cookie sessionCookie = loginRes.getResponse().getCookie("MERQO_SESSION");
        assertNotNull(sessionCookie);

        // 5. Re-running bootstrap stays strictly idempotent (still 1 owner)
        ownerBootstrapService.bootstrapOwner();
        assertEquals(1, userRepository.countByAccountType(AccountType.OWNER));
    }

    private static String envOrDefault(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
