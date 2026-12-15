package com.merqo.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.merqo.access.AccountType;
import com.merqo.catalog.domain.DiscountType;
import com.merqo.catalog.domain.Scope;
import com.merqo.promotion.PromotionService;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PosVariantSearchIntegrationTest extends PosIntegrationSupport {

    @Test
    @DisplayName(
            "POS variant search matches name, SKU, and partial barcode with promo price, stock, scope 404, and zero cost keys")
    void posVariantSearchReturnsAvailabilityAndPromoWithoutCostKeys() throws Exception {
        UUID dmId = locationId("DM");
        UUID utId = locationId("UT");
        ProductFixture stocked = createProductFixture("SearchStock", "1000.00", "450.00");
        ProductFixture zeroStock = createProductFixture("SearchZero", "600.00", "250.00");
        addOpeningStock(dmId, stocked.variant().getId(), 7);

        Instant now = Instant.now();
        promotionService.create(
                ownerContext(),
                new PromotionService.PromotionRequest(
                        "POS Flash 10% " + shortId(),
                        DiscountType.PERCENT,
                        new BigDecimal("10"),
                        Scope.POS,
                        false,
                        Set.of(dmId),
                        Set.of(stocked.variant().getId()),
                        now.minus(1, ChronoUnit.DAYS),
                        now.plus(7, ChronoUnit.DAYS),
                        null,
                        PromotionService.ConflictAction.REFUSE));

        Cookie cashier = createAndSignIn("pos.search", AccountType.STAFF, "CASHIER", dmId, null);

        // Search by product name
        MvcResult byNameRes =
                mockMvc.perform(
                                get("/api/v1/catalog/variants")
                                        .cookie(cashier)
                                        .param("q", stocked.product().getName())
                                        .param("activeOnly", "true")
                                        .param("scope", "POS")
                                        .param("locationId", dmId.toString())
                                        .param("size", "20"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items.length()").value(1))
                        .andReturn();
        JsonNode item =
                MAPPER.readTree(byNameRes.getResponse().getContentAsString()).get("items").get(0);
        assertEquals(stocked.variant().getId().toString(), item.get("id").asText());
        assertEquals(0, new BigDecimal("1000.00").compareTo(item.get("listPrice").decimalValue()));
        assertEquals(
                0, new BigDecimal("900.00").compareTo(item.get("netUnitPrice").decimalValue()));
        assertEquals(7, item.get("availableQuantity").asInt());
        assertEquals(7, item.get("stock").get("available").asInt());
        assertEquals("PERCENT", item.get("promotion").get("discountType").asText());

        // Jackson key privacy check: cashier must NEVER see any cost key
        assertNoForbiddenCostKeys(item, "cashier POS variant search item");
        assertFalse(item.has("cost"));
        assertFalse(item.has("costPrice"));
        assertFalse(item.has("unitCost"));
        assertFalse(item.has("belowCost"));
        assertFalse(item.has("belowCostWarning"));

        // Search by SKU
        mockMvc.perform(
                        get("/api/v1/catalog/variants")
                                .cookie(cashier)
                                .param("q", stocked.variant().getSku())
                                .param("activeOnly", "true")
                                .param("scope", "POS")
                                .param("locationId", dmId.toString())
                                .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].sku").value(stocked.variant().getSku()));

        // Search by partial barcode
        String partialBarcode = stocked.barcode().substring(0, 8);
        mockMvc.perform(
                        get("/api/v1/catalog/variants")
                                .cookie(cashier)
                                .param("q", partialBarcode)
                                .param("activeOnly", "true")
                                .param("scope", "POS")
                                .param("locationId", dmId.toString())
                                .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(stocked.variant().getId().toString()));

        // Zero-stock variant reports 0 availability
        MvcResult zeroRes =
                mockMvc.perform(
                                get("/api/v1/catalog/variants")
                                        .cookie(cashier)
                                        .param("q", zeroStock.variant().getSku())
                                        .param("activeOnly", "true")
                                        .param("scope", "POS")
                                        .param("locationId", dmId.toString())
                                        .param("size", "20"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items.length()").value(1))
                        .andReturn();
        JsonNode zeroItem =
                MAPPER.readTree(zeroRes.getResponse().getContentAsString()).get("items").get(0);
        assertEquals(0, zeroItem.get("availableQuantity").asInt());
        assertFalse(zeroItem.has("costPrice"));
        assertFalse(zeroItem.has("belowCost"));

        // Out-of-scope location must return 404
        mockMvc.perform(
                        get("/api/v1/catalog/variants")
                                .cookie(cashier)
                                .param("q", stocked.variant().getSku())
                                .param("activeOnly", "true")
                                .param("scope", "POS")
                                .param("locationId", utId.toString())
                                .param("size", "20"))
                .andExpect(status().isNotFound());

        // Owner with cost permission still receives costPrice/belowCost
        Cookie owner = signIn("owner");
        MvcResult ownerRes =
                mockMvc.perform(
                                get("/api/v1/catalog/variants")
                                        .cookie(owner)
                                        .param("q", stocked.variant().getSku())
                                        .param("activeOnly", "true")
                                        .param("scope", "POS")
                                        .param("locationId", dmId.toString())
                                        .param("size", "20"))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode ownerItem =
                MAPPER.readTree(ownerRes.getResponse().getContentAsString()).get("items").get(0);
        assertTrue(ownerItem.has("costPrice"));
    }
}
