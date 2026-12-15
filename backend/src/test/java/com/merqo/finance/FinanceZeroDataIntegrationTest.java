package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

import com.merqo.common.web.CsrfTestSupport;

/**
 * Phase 9-lite Slice B test: verifies every report, dashboard, Action Center, and CSV endpoint
 * works cleanly against a completely empty database with zero sales, zero products, and zero
 * locations, returning zero figures and {@code null} margins/ratios instead of errors or NaN.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = ClassMode.AFTER_CLASS)
class FinanceZeroDataIntegrationTest {

    private static final String SCHEMA = "zero_data_finance_test";
    private static final String OWNER_USER = "zeroowner";
    private static final String OWNER_PASS = "ZeroDataPass123!";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void emptySchemaProperties(DynamicPropertyRegistry registry) throws Exception {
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
        registry.add("merqo.initial-owner-username", () -> OWNER_USER);
        registry.add("merqo.initial-owner-email", () -> "zero@merqo.test");
        registry.add("merqo.initial-owner-password", () -> OWNER_PASS);
    }

    @AfterAll
    static void dropEmptySchema() throws Exception {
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
            "All finance reports, CSV exports, and Action Center succeed on a zero-data database with zero figures and null margins")
    void allReportsAndActionCenterSucceedOnCompletelyEmptyDatabase() throws Exception {
        Cookie ownerCookie = loginOwner();

        for (String suffix : new String[] {"", "?from=2099-01-01&to=2099-01-31"}) {
            // Overview
            JsonNode overview = getJson("/api/v1/reports/overview" + suffix, ownerCookie);
            assertEquals(0, overview.at("/kpis/netSales/current").decimalValue().signum());
            assertEquals(0, overview.at("/kpis/grossProfit/current").decimalValue().signum());
            assertEquals(0, overview.at("/kpis/operatingProfit/current").decimalValue().signum());
            assertEquals(0, overview.at("/kpis/cashReceived/current").decimalValue().signum());
            assertFalse(overview.at("/kpis").has("grossMarginPercent"));
            assertFalse(overview.at("/kpis").has("operatingMarginPercent"));
            assertFalse(overview.at("/kpis/netSales/percentChange").isNumber());
            assertTrue(overview.at("/trend").isArray());
            assertFalse(overview.at("/trend").isEmpty());

            // Profit & Loss
            JsonNode pnl = getJson("/api/v1/reports/profit-loss" + suffix, ownerCookie);
            assertEquals(0, pnl.at("/current/netSales").decimalValue().signum());
            assertEquals(0, pnl.at("/current/operatingProfit").decimalValue().signum());
            assertFalse(pnl.at("/current").has("grossMarginPercent"));
            assertFalse(pnl.at("/current").has("operatingMarginPercent"));
            assertTrue(pnl.at("/costLines").isArray());

            // Branches (owner sees empty list cleanly on zero-location fresh DB)
            JsonNode branches = getJson("/api/v1/reports/branches" + suffix, ownerCookie);
            assertTrue(branches.at("/branches").isArray());
            assertEquals(0, branches.at("/branches").size());

            // Products & Staff
            JsonNode products = getJson("/api/v1/reports/products" + suffix, ownerCookie);
            assertEquals(0, products.get("totalMatching").asInt());
            assertEquals(0, products.get("products").size());

            JsonNode staff = getJson("/api/v1/reports/staff" + suffix, ownerCookie);
            assertEquals(0, staff.get("staff").size());

            // Stock valuation
            JsonNode stock = getJson("/api/v1/reports/stock" + suffix, ownerCookie);
            assertEquals(0, stock.get("onHandUnits").asInt());
            assertEquals(0, stock.get("stockValueAtCost").decimalValue().signum());
            assertFalse(stock.has("returnOnStockPercent"));

            // Investment
            JsonNode investment = getJson("/api/v1/reports/investment" + suffix, ownerCookie);
            assertEquals(0, investment.get("netInvestedCapital").decimalValue().signum());
            assertFalse(investment.has("periodReturnOnStockPercent"));

            // Orders performance
            JsonNode ordersPerf =
                    getJson("/api/v1/reports/orders-performance" + suffix, ownerCookie);
            assertEquals(0, ordersPerf.get("totalCreated").asLong());
            assertTrue(ordersPerf.get("confirmationRatePercent").isNull());
            assertTrue(ordersPerf.get("cancellationRatePercent").isNull());
            assertTrue(ordersPerf.get("deliverySuccessRatePercent").isNull());
            assertTrue(ordersPerf.get("refusalRatePercent").isNull());

            // CSV exports
            String profitCsv =
                    mockMvc.perform(get("/api/v1/reports/profit.csv" + suffix).cookie(ownerCookie))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(profitCsv.contains("Section,Location,Line"));
            assertTrue(profitCsv.contains("Net Sales (ex-tax)"));

            String productsCsv =
                    mockMvc.perform(
                                    get("/api/v1/reports/products.csv" + suffix)
                                            .cookie(ownerCookie))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertTrue(productsCsv.contains("SKU,Product,Variant"));
        }

        // Debts & Action Center (and confirm removed endpoint returns 404)
        JsonNode debts = getJson("/api/v1/reports/debts", ownerCookie);
        assertEquals(0, debts.at("/supplierPayables/totalPayable").decimalValue().signum());
        assertEquals(0, debts.at("/courierReceivables/totalWithCourier").decimalValue().signum());

        mockMvc.perform(get("/api/v1/reports/definitions").cookie(ownerCookie))
                .andExpect(status().isNotFound());

        JsonNode actionCenter = getJson("/api/v1/action-center", ownerCookie);
        assertEquals(0, actionCenter.get("totalCount").asInt());
        assertTrue(actionCenter.get("items").isArray());
        assertEquals(0, actionCenter.get("items").size());
    }

    private JsonNode getJson(String uri, Cookie cookie) throws Exception {
        MvcResult result =
                mockMvc.perform(get(uri).cookie(cookie)).andExpect(status().isOk()).andReturn();
        String raw = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(raw.contains("NaN"), uri + " leaked NaN: " + raw);
        assertFalse(raw.contains("Infinity"), uri + " leaked Infinity: " + raw);
        return objectMapper.readTree(raw);
    }

    private Cookie loginOwner() throws Exception {
        MvcResult firstLogin =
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
                        .andExpect(jsonPath("$.mustChangePassword").value(true))
                        .andReturn();
        Cookie tempCookie = firstLogin.getResponse().getCookie("MERQO_SESSION");
        String newPass = "ZeroDataRotatedPass456!";
        mockMvc.perform(
                        post("/api/v1/auth/change-password")
                                .cookie(tempCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"currentPassword\":\""
                                                + OWNER_PASS
                                                + "\",\"newPassword\":\""
                                                + newPass
                                                + "\"}"))
                .andExpect(status().isNoContent());
        MvcResult relogin =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + OWNER_USER
                                                        + "\",\"password\":\""
                                                        + newPass
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.mustChangePassword").value(false))
                        .andReturn();
        return relogin.getResponse().getCookie("MERQO_SESSION");
    }

    private static String envOrDefault(String key, String fallback) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? fallback : v;
    }
}
