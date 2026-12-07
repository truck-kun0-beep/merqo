package com.merqo.transfer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.merqo.access.ScopeTestSupport;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockBalanceRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;

/**
 * Integration tests covering the full HTTP stock transfer lifecycle against PostgreSQL.
 *
 * <p>Regression coverage for state transitions (request -> approve -> dispatch -> receive, reject,
 * invalid double-approve 409 conflict, and over-dispatch 422 validation) plus resulting stock
 * balances at source and destination locations.
 */
class TransferLifecycleIntegrationTest extends ScopeTestSupport {

    private static final String SKU_PREFIX = "TEST-TRF-";
    private static final String WAREHOUSE_CODE = "WH";
    private static final String BRANCH_CODE = "DM";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private LocationRepository locationRepository;

    @Autowired private StockBalanceRepository balanceRepository;

    @Test
    @DisplayName("request, approve, dispatch, and receive moves stock from warehouse to branch")
    void fullLifecycleMovesStockFromSourceToDestination() throws Exception {
        Cookie owner = signIn("owner");
        Location warehouse = location(WAREHOUSE_CODE);
        Location branch = location(BRANCH_CODE);
        UUID variantId = createVariant(owner);
        adjust(owner, warehouse.getId(), variantId, 10);

        String transferId =
                requestTransfer(owner, warehouse.getId(), branch.getId(), variantId, 4, "Restock");

        mockMvc.perform(
                        post("/api/v1/transfers/{id}/approve", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 4)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // Approving a second time must be rejected with 409 INVALID_TRANSITION.
        mockMvc.perform(
                        post("/api/v1/transfers/{id}/approve", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 4)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TRANSITION"));

        // Dispatching more than approved must fail with 422 validation error.
        mockMvc.perform(
                        post("/api/v1/transfers/{id}/dispatch", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 5)))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(
                        post("/api/v1/transfers/{id}/dispatch", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 4)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISPATCHED"));

        StockBalance whAfterDispatch =
                balanceRepository
                        .findByLocationIdAndVariantId(warehouse.getId(), variantId)
                        .orElseThrow();
        assertEquals(6, whAfterDispatch.getOnHand());

        mockMvc.perform(
                        post("/api/v1/transfers/{id}/receive", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 4)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"));

        StockBalance dmAfterReceive =
                balanceRepository
                        .findByLocationIdAndVariantId(branch.getId(), variantId)
                        .orElseThrow();
        assertEquals(4, dmAfterReceive.getOnHand());

        mockMvc.perform(get("/api/v1/transfers/{id}", transferId).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RECEIVED"))
                .andExpect(jsonPath("$.history.length()").value(4));
    }

    @Test
    @DisplayName("a requested transfer can be rejected and leaves stock unchanged")
    void rejectRequestedTransferLeavesStockUnchanged() throws Exception {
        Cookie owner = signIn("owner");
        Location warehouse = location(WAREHOUSE_CODE);
        Location branch = location(BRANCH_CODE);
        UUID variantId = createVariant(owner);
        adjust(owner, warehouse.getId(), variantId, 6);

        String transferId =
                requestTransfer(owner, warehouse.getId(), branch.getId(), variantId, 2, "Check");

        mockMvc.perform(
                        post("/api/v1/transfers/{id}/reject", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Not needed now\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        mockMvc.perform(
                        post("/api/v1/transfers/{id}/dispatch", transferId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(linePayload(variantId, 2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TRANSITION"));

        StockBalance whAfterReject =
                balanceRepository
                        .findByLocationIdAndVariantId(warehouse.getId(), variantId)
                        .orElseThrow();
        assertEquals(6, whAfterReject.getOnHand());
    }

    private Location location(String code) {
        return locationRepository.findByCodeIgnoreCase(code).orElseThrow();
    }

    private UUID createVariant(Cookie owner) throws Exception {
        String code = SKU_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        MvcResult productRes =
                mockMvc.perform(
                                post("/api/v1/catalog/products")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"productCode\":\""
                                                        + code
                                                        + "\",\"name\":\"Transfer test product\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        String productId = readJson(productRes).get("id").asText();

        String barcode = "89" + UUID.randomUUID().toString().replace("-", "").substring(0, 11);
        MvcResult variantRes =
                mockMvc.perform(
                                post("/api/v1/catalog/products/{id}/variants", productId)
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"sku\":\""
                                                        + code
                                                        + "-V1\",\"sellingPrice\":\"500\",\"barcode\":\""
                                                        + barcode
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(readJson(variantRes).get("id").asText());
    }

    private void adjust(Cookie owner, UUID locationId, UUID variantId, int quantityDelta)
            throws Exception {
        mockMvc.perform(
                        post("/api/v1/inventory/adjustments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"locationId\":\""
                                                + locationId
                                                + "\",\"reason\":\"FOUND\",\"lines\":[{\"variantId\":\""
                                                + variantId
                                                + "\",\"quantityDelta\":"
                                                + quantityDelta
                                                + "}]}"))
                .andExpect(status().isCreated());
    }

    private String requestTransfer(
            Cookie owner, UUID sourceId, UUID destId, UUID variantId, int qty, String note)
            throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/transfers")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"sourceLocationId\":\""
                                                        + sourceId
                                                        + "\",\"destinationLocationId\":\""
                                                        + destId
                                                        + "\",\"note\":\""
                                                        + note
                                                        + "\",\"lines\":[{\"variantId\":\""
                                                        + variantId
                                                        + "\",\"quantity\":"
                                                        + qty
                                                        + "}]}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("REQUESTED"))
                        .andReturn();
        return readJson(result).get("id").asText();
    }

    private static String linePayload(UUID variantId, int quantity) {
        return "{\"lines\":[{\"variantId\":\"" + variantId + "\",\"quantity\":" + quantity + "}]}";
    }

    private static JsonNode readJson(MvcResult result) throws Exception {
        return MAPPER.readTree(result.getResponse().getContentAsString());
    }
}
