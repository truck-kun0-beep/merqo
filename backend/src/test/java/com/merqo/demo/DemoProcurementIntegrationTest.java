package com.merqo.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.persistence.GoodsReceiptRepository;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.procurement.persistence.SupplierRepository;

/**
 * Verifies {@link DemoProcurementContributor}: 6 suppliers, 15 POs across all 7 statuses and 4
 * locations, 5+ variants with price history over time preserving Phase 2 current costs,
 * multi-bucket aging + advance, and strict idempotency.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DemoProcurementIntegrationTest extends PosIntegrationSupport {

    @Autowired private DemoProcurementContributor contributor;
    @Autowired private SupplierRepository supplierRepository;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;
    @Autowired private GoodsReceiptRepository goodsReceiptRepository;
    @Autowired private SupplierLedgerEntryRepository ledgerEntryRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository costHistoryRepository;
    @Autowired private ObjectMapper json;

    @Test
    @DisplayName(
            "demo procurement contributor seeds 6 suppliers, all PO states, price history preserving current costs, aging buckets, advance, and is idempotent")
    void seedsProcurementDemoDatasetIdempotently() throws Exception {
        // 1. 6 suppliers (5 active, 1 inactive)
        List<String> expectedSupplierKeys =
                List.of(
                        "demo-sup-knitwear",
                        "demo-sup-denim",
                        "demo-sup-jewels",
                        "demo-sup-footwear",
                        "demo-sup-wholesale",
                        "demo-sup-legacy");
        for (String key : expectedSupplierKeys) {
            Supplier sup = supplierRepository.findByDemoKey(key).orElse(null);
            assertNotNull(sup, "Missing demo supplier: " + key);
            if ("demo-sup-legacy".equals(key)) {
                assertFalse(sup.isActive());
            } else {
                assertTrue(sup.isActive());
            }
        }

        // 2. 15 POs across all 7 statuses
        Set<PurchaseOrderStatus> seenStatuses = EnumSet.noneOf(PurchaseOrderStatus.class);
        for (int i = 1; i <= 15; i++) {
            String poKey = String.format("demo-po-%02d", i);
            PurchaseOrder po = purchaseOrderRepository.findByDemoKey(poKey).orElse(null);
            assertNotNull(po, "Missing demo PO: " + poKey);
            seenStatuses.add(po.getStatus());
        }
        assertEquals(EnumSet.allOf(PurchaseOrderStatus.class), seenStatuses);

        // 3. Preserve Phase 2 current costs for the 5 variants with price history
        assertCurrentCost("var-tee-black", "400.00");
        assertCurrentCost("var-hoodie-m", "1200.00");
        assertCurrentCost("var-jeans-32", "1500.00");
        assertCurrentCost("var-sneaker-42", "1900.00");
        assertCurrentCost("var-necklace-g", "3100.00");

        // 4. Verify search-by-product shows price rise flag on TE-100-BLK and 2 suppliers on
        // JN-300-32
        Cookie owner = signIn("owner");
        String teeSearchBody =
                mockMvc.perform(
                                get("/api/v1/suppliers/search-by-product?q=TE-100-BLK")
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode teeSuppliers =
                json.readTree(teeSearchBody).get("variants").get(0).get("suppliers");
        boolean foundRise = false;
        for (JsonNode sup : teeSuppliers) {
            if ("Dhaka Knitwear Ltd".equals(sup.get("supplierName").asText())) {
                assertTrue(sup.get("priceRiseFlag").asBoolean());
                foundRise = true;
            }
        }
        assertTrue(foundRise);

        String jeansSearchBody =
                mockMvc.perform(
                                get("/api/v1/suppliers/search-by-product?q=JN-300-32")
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode jeansSuppliers =
                json.readTree(jeansSearchBody).get("variants").get(0).get("suppliers");
        assertTrue(jeansSuppliers.size() >= 2);

        // 5. Payables aging shows multiple overdue buckets + 1 advance
        String payablesBody =
                mockMvc.perform(get("/api/v1/suppliers/payables").cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode payablesJson = json.readTree(payablesBody);
        JsonNode totals = payablesJson.get("totals");
        assertTrue(
                new BigDecimal(totals.get("overdue1To30").asText()).compareTo(BigDecimal.ZERO) > 0);
        assertTrue(
                new BigDecimal(totals.get("overdue31To60").asText()).compareTo(BigDecimal.ZERO)
                        > 0);
        assertTrue(new BigDecimal(totals.get("advance").asText()).compareTo(BigDecimal.ZERO) > 0);

        // 6. Idempotency: re-running contributor.seed() creates 0 extra rows
        long supCount = supplierRepository.count();
        long poCount = purchaseOrderRepository.count();
        long grnCount = goodsReceiptRepository.count();
        long ledCount = ledgerEntryRepository.count();
        contributor.seed();
        assertEquals(supCount, supplierRepository.count());
        assertEquals(poCount, purchaseOrderRepository.count());
        assertEquals(grnCount, goodsReceiptRepository.count());
        assertEquals(ledCount, ledgerEntryRepository.count());
    }

    private void assertCurrentCost(String variantDemoKey, String expectedCost) {
        ProductVariant v = variantRepository.findByDemoKey(variantDemoKey).orElseThrow();
        BigDecimal latest = costHistoryRepository.findLatest(v.getId()).orElseThrow().getValue();
        assertEquals(0, new BigDecimal(expectedCost).compareTo(latest));
    }
}
