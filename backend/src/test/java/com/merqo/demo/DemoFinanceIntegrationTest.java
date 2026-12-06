package com.merqo.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.domain.policy.InsightType;

/**
 * Verifies {@link DemoFinanceContributor} seeding: 60-day POS & online history, 4-month costs,
 * allocation rules, capital entries, Phase 2 cost preservation, all 15 Action Center rules, and
 * strict idempotency.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DemoFinanceIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private DemoSeeder demoSeeder;
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository costHistoryRepository;
    @Autowired private Clock clock;

    @Test
    @DisplayName(
            "demo finance seeder creates 60d history, costs/allocation/capital, triggers all 15 Action Center rules, and is idempotent")
    void seedsHistoryInsightsAndIsIdempotent() throws Exception {
        int salesCount = count("sales");
        int ordersCount = count("orders");
        int costsCount = count("cost_entry_versions");
        int schedulesCount = count("cost_schedule_versions");
        int rulesCount = count("allocation_rule_versions");
        int capitalCount = count("capital_entries");
        int movementsCount = count("stock_movements");

        assertTrue(salesCount >= 120, "Expected >=120 POS sales in demo mode, got " + salesCount);
        assertTrue(
                ordersCount >= 40, "Expected >=40 online orders in demo mode, got " + ordersCount);
        assertTrue(costsCount >= 20, "Expected multi-month cost entries, got " + costsCount);
        assertTrue(schedulesCount >= 5, "Expected cost schedules, got " + schedulesCount);
        assertTrue(rulesCount >= 2, "Expected >=2 allocation rules, got " + rulesCount);
        assertTrue(capitalCount >= 2, "Expected >=2 capital entries, got " + capitalCount);

        // Phase 2 current variant costs must remain untouched
        assertCurrentCost("var-tee-black", "400.00");
        assertCurrentCost("var-hoodie-m", "1200.00");
        assertCurrentCost("var-jeans-32", "1500.00");
        assertCurrentCost("var-sneaker-42", "1900.00");
        assertCurrentCost("var-necklace-g", "3100.00");

        // All 15 Action Center insight types must fire for demo owner
        Cookie ownerCookie = signIn("owner");
        JsonNode ac =
                readJson(
                        mockMvc.perform(get("/api/v1/action-center").cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        Set<InsightType> seenTypes = EnumSet.noneOf(InsightType.class);
        for (JsonNode item : ac.get("items")) {
            seenTypes.add(InsightType.valueOf(item.get("type").asString()));
        }
        assertEquals(
                15,
                seenTypes.size(),
                "Expected all 15 Action Center rules in demo mode, missing from: " + seenTypes);

        // Verify 60-day overview shows real non-zero sales and grossProfit == netSales - cogs
        LocalDate today = BusinessTime.today(clock);
        JsonNode overview =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/overview")
                                                .param("from", today.minusDays(59).toString())
                                                .param("to", today.toString())
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        JsonNode pnl = overview.get("profitSummary");
        assertTrue(pnl.get("netSales").decimalValue().compareTo(BigDecimal.ZERO) > 0);
        assertEquals(
                0,
                pnl.get("netSales")
                        .decimalValue()
                        .subtract(pnl.get("cogs").decimalValue())
                        .compareTo(pnl.get("grossProfit").decimalValue()));
        assertTrue(overview.get("unconfirmedCostsPresent").asBoolean());

        // Verify strict idempotency across a second DemoSeeder run
        demoSeeder.run(null);

        assertEquals(salesCount, count("sales"));
        assertEquals(ordersCount, count("orders"));
        assertEquals(costsCount, count("cost_entry_versions"));
        assertEquals(schedulesCount, count("cost_schedule_versions"));
        assertEquals(rulesCount, count("allocation_rule_versions"));
        assertEquals(capitalCount, count("capital_entries"));
        assertEquals(movementsCount, count("stock_movements"));
    }

    private void assertCurrentCost(String varDemoKey, String expected) {
        ProductVariant v = variantRepository.findByDemoKey(varDemoKey).orElseThrow();
        BigDecimal latest = costHistoryRepository.findLatest(v.getId()).orElseThrow().getValue();
        assertEquals(0, new BigDecimal(expected).compareTo(latest));
    }

    private int count(String table) {
        Integer c = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return c == null ? 0 : c;
    }

    private JsonNode readJson(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Cookie signIn(String accountKey) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return result.getResponse().getCookie(SESSION_COOKIE);
    }
}
