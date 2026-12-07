package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.common.web.CsrfTestSupport;

/**
 * Phase 9-lite Slice B test: verifies all period report endpoints return valid zero figures and
 * {@code null} margins when queried over an empty far-year range ({@code 2099-01-01..2099-01-31})
 * even when locations and catalog data exist.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FarYearEmptyReportsIntegrationTest {

    private static final String FAR_RANGE = "?from=2099-01-01&to=2099-01-31";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName(
            "Far-year empty date range across existing locations returns zero figures and null margins")
    void farYearEmptyRangeReturnsZeroSalesAndNullMargins() throws Exception {
        MvcResult login =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"owner\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie ownerCookie = login.getResponse().getCookie("MERQO_SESSION");

        JsonNode overview = getJson("/api/v1/reports/overview" + FAR_RANGE, ownerCookie);
        assertEquals(0, overview.at("/kpis/netSales/current").decimalValue().signum());
        assertEquals(0, overview.at("/kpis/grossProfit/current").decimalValue().signum());
        assertFalse(overview.at("/kpis").has("grossMarginPercent"));
        assertFalse(overview.at("/kpis").has("operatingMarginPercent"));

        JsonNode pnl = getJson("/api/v1/reports/profit-loss" + FAR_RANGE, ownerCookie);
        assertEquals(0, pnl.at("/current/netSales").decimalValue().signum());
        assertFalse(pnl.at("/current").has("grossMarginPercent"));
        assertFalse(pnl.at("/current").has("operatingMarginPercent"));

        JsonNode branches = getJson("/api/v1/reports/branches" + FAR_RANGE, ownerCookie);
        assertTrue(branches.at("/branches").isArray());
        assertFalse(branches.at("/branches").isEmpty());
        for (JsonNode b : branches.at("/branches")) {
            assertEquals(0, b.get("netSales").decimalValue().signum());
            assertFalse(b.has("operatingMarginPercent"));
            assertFalse(b.has("cancellationRatePercent"));
        }

        JsonNode products = getJson("/api/v1/reports/products" + FAR_RANGE, ownerCookie);
        assertEquals(0, products.get("totalMatching").asInt());
        assertEquals(0, products.get("products").size());

        JsonNode staff = getJson("/api/v1/reports/staff" + FAR_RANGE, ownerCookie);
        assertEquals(0, staff.get("staff").size());

        JsonNode ordersPerf =
                getJson("/api/v1/reports/orders-performance" + FAR_RANGE, ownerCookie);
        assertEquals(0, ordersPerf.get("totalCreated").asLong());
        assertTrue(ordersPerf.get("confirmationRatePercent").isNull());
        assertTrue(ordersPerf.get("cancellationRatePercent").isNull());

        getJson("/api/v1/reports/stock" + FAR_RANGE, ownerCookie);
        getJson("/api/v1/reports/investment" + FAR_RANGE, ownerCookie);
        getJson("/api/v1/action-center" + FAR_RANGE, ownerCookie);

        mockMvc.perform(get("/api/v1/reports/profit.csv" + FAR_RANGE).cookie(ownerCookie))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/reports/products.csv" + FAR_RANGE).cookie(ownerCookie))
                .andExpect(status().isOk());
    }

    private JsonNode getJson(String uri, Cookie cookie) throws Exception {
        MvcResult result =
                mockMvc.perform(get(uri).cookie(cookie)).andExpect(status().isOk()).andReturn();
        String raw = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(raw.contains("NaN"), uri + " leaked NaN: " + raw);
        assertFalse(raw.contains("Infinity"), uri + " leaked Infinity: " + raw);
        return objectMapper.readTree(raw);
    }
}
