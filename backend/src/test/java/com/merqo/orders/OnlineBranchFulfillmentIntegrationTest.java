package com.merqo.orders;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.UserPermissionOverride;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.integration.IntegrationAuthFilter;
import com.merqo.integration.IntegrationClient;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.integration.SecretCipher;
import com.merqo.inventory.InventoryPolicy;
import com.merqo.inventory.InventoryPolicyRepository;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockMovement;
import com.merqo.inventory.StockMovementRepository;
import com.merqo.inventory.domain.MovementType;
import com.merqo.orders.domain.RequestSignature;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.settings.SettingKey;
import com.merqo.user.AppUser;

/**
 * Phase 7B Slice D end-to-end tests: branch fulfilment for online orders, stock_sources DESK_ONLY
 * vs ALL_FLAGGED, sells_online toggle, per-location availability privacy, atomic move, downstream
 * ship/cancel/return inspection at branch, branch read-only visibility, POS reservation conflict,
 * and concurrency races.
 */
class OnlineBranchFulfillmentIntegrationTest extends PosIntegrationSupport {

    @Autowired private ObjectMapper json;
    @Autowired private StockMovementRepository stockMovementRepository;
    @Autowired private InventoryPolicyRepository policyRepository;
    @Autowired private IntegrationClientRepository clientRepository;

    @Autowired
    private com.merqo.tenancy.IntegrationKeyDirectoryService integrationKeyDirectoryService;

    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private SecretCipher secretCipher;

    @Test
    @DisplayName(
            "full branch fulfilment lifecycle: confirm, insufficient suggests branch, atomic move, cancel, ship, return to branch inspection, branch read-only privacy, and POS block")
    void branchFulfillmentLifecycleAndVisibility() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        UUID dmId = locationId("DM");
        UUID utId = locationId("UT");
        Cookie owner = signIn("owner");

        Cookie whOrderStaff =
                createAndSignIn(
                        "s4wh." + suffix, AccountType.STAFF, "ONLINE_ORDER_STAFF", whId, null);

        ProductFixture fxA = createProductFixture("SLDA-" + suffix, "900.00", "400.00");
        ProductFixture fxB = createProductFixture("SLDB-" + suffix, "700.00", "300.00");

        // WH has 1 unit of fxA and 5 of fxB; DM has 5 units of both; UT has 4 of both.
        addOpeningStock(whId, fxA.variant().getId(), 1);
        addOpeningStock(whId, fxB.variant().getId(), 5);
        addOpeningStock(dmId, fxA.variant().getId(), 5);
        addOpeningStock(dmId, fxB.variant().getId(), 5);
        addOpeningStock(utId, fxA.variant().getId(), 4);
        addOpeningStock(utId, fxB.variant().getId(), 4);

        // 1. Create manual order qty 2 of fxA + 1 of fxB (cannot be fulfilled at WH)
        MvcResult createdRes =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(whOrderStaff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName": "Ayesha Rahman",
                                                  "phone": "01711009988",
                                                  "address": "House 10, Road 5, Dhanmondi",
                                                  "district": "Dhaka",
                                                  "lines": [
                                                    {"sku": "%s", "quantity": 2},
                                                    {"sku": "%s", "quantity": 1}
                                                  ],
                                                  "paymentMode": "COD",
                                                  "confirmNow": false
                                                }
                                                """
                                                        .formatted(
                                                                fxA.variant().getSku(),
                                                                fxB.variant().getSku())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID orderId =
                UUID.fromString(
                        json.readTree(createdRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // 2. Staff availability & order detail expose desk onHand/reserved AND branch
        // available-only
        MvcResult availRes =
                mockMvc.perform(
                                get("/api/v1/orders/availability?sku=" + fxA.variant().getSku())
                                        .cookie(whOrderStaff))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items[0].locations").isArray())
                        .andExpect(jsonPath("$.canFulfilLocations").isArray())
                        .andReturn();
        JsonNode availJson = json.readTree(availRes.getResponse().getContentAsString());
        assertNoKeysPresent(
                availJson,
                Set.of(
                        "costPrice",
                        "unitCost",
                        "totalCost",
                        "profit",
                        "margin",
                        "money",
                        "sellingPrice",
                        "unitPrice"));
        JsonNode locArray = availJson.get("items").get(0).get("locations");
        boolean checkedDmBranchPrivacy = false;
        boolean checkedWhDeskRaw = false;
        for (JsonNode locNode : locArray) {
            if ("DM".equals(locNode.get("locationCode").asText())) {
                assertFalse(
                        locNode.has("onHand"),
                        "Branch row in /orders/availability must omit onHand for WH order staff");
                assertFalse(
                        locNode.has("reserved"),
                        "Branch row in /orders/availability must omit reserved for WH order staff");
                assertEquals(5, locNode.get("available").asInt());
                checkedDmBranchPrivacy = true;
            }
            if ("WH".equals(locNode.get("locationCode").asText())) {
                assertEquals(1, locNode.get("onHand").asInt());
                checkedWhDeskRaw = true;
            }
        }
        assertTrue(checkedDmBranchPrivacy && checkedWhDeskRaw);

        // 3. Confirming at desk (default WH) fails INSUFFICIENT_STOCK suggesting DM/UT, leaving
        // fxB reserved at WH == 0 (all-or-nothing)
        MvcResult failConfirm =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/confirm")
                                        .cookie(whOrderStaff)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{}"))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INSUFFICIENT_STOCK))
                        .andReturn();
        String failMsg =
                json.readTree(failConfirm.getResponse().getContentAsString())
                        .get("detail")
                        .asText();
        assertTrue(failMsg.contains(fxA.variant().getSku()));
        assertTrue(failMsg.contains("Dhanmondi"));
        assertEquals(0, inventoryService.balanceOf(whId, fxB.variant().getId()).getReserved());

        // 4. Confirm at DM branch succeeds, reserves at DM (WH stays 0)
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/confirm")
                                .cookie(whOrderStaff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"fulfillmentLocationId": "%s", "note": "Fulfil from DM"}
                                        """
                                                .formatted(dmId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.fulfillmentLocationId").value(dmId.toString()))
                .andExpect(jsonPath("$.fulfillmentLocationCode").value("DM"));
        assertEquals(2, inventoryService.balanceOf(dmId, fxA.variant().getId()).getReserved());
        assertEquals(1, inventoryService.balanceOf(dmId, fxB.variant().getId()).getReserved());
        assertEquals(0, inventoryService.balanceOf(whId, fxA.variant().getId()).getReserved());

        // 5. Branch visibility: DM staff with ORDER_VIEW sees read-only without
        // money/COD/phoneHistory and gets 404 on mutations; UT staff with ORDER_VIEW@UT gets 404;
        // cashier gets 403
        Cookie dmManager =
                createUserWithRole(
                        "s4.dmmgr." + suffix,
                        AccountType.STAFF,
                        dmId,
                        List.of(
                                Permission.ORDER_VIEW,
                                Permission.INVENTORY_VIEW,
                                Permission.INVENTORY_ADJUST));
        Cookie utManager =
                createUserWithRole(
                        "s4.utmgr." + suffix,
                        AccountType.STAFF,
                        utId,
                        List.of(Permission.ORDER_VIEW));

        MvcResult dmDetailRes =
                mockMvc.perform(get("/api/v1/orders/" + orderId).cookie(dmManager))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.readOnlyBranchView").value(true))
                        .andExpect(jsonPath("$.customerName").value("Ayesha Rahman"))
                        .andReturn();
        JsonNode dmDetail = json.readTree(dmDetailRes.getResponse().getContentAsString());
        assertFalse(dmDetail.has("paymentPosition"));
        assertFalse(dmDetail.has("phoneHistory"));
        assertFalse(dmDetail.has("riskTier"));
        assertFalse(dmDetail.has("codAmount"));
        assertFalse(dmDetail.has("advanceAmount"));
        assertFalse(dmDetail.has("total"));

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/cancel")
                                .cookie(dmManager)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/cancel")
                                .cookie(signIn("manager-dm"))
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/orders/" + orderId).cookie(utManager))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/orders/" + orderId).cookie(signIn("cashier")))
                .andExpect(status().is(anyOf(is(403), is(404))));

        // 6. Atomic location move: failed move to WH leaves DM reservation intact; move DM -> UT
        // works
        mockMvc.perform(
                        put("/api/v1/orders/" + orderId + "/fulfillment-location")
                                .cookie(whOrderStaff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fulfillmentLocationId\":\"" + whId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INSUFFICIENT_STOCK));
        assertEquals(2, inventoryService.balanceOf(dmId, fxA.variant().getId()).getReserved());

        mockMvc.perform(
                        put("/api/v1/orders/" + orderId + "/fulfillment-location")
                                .cookie(whOrderStaff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fulfillmentLocationId\":\"" + utId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentLocationId").value(utId.toString()))
                .andExpect(jsonPath("$.fulfillmentLocationCode").value("UT"));
        assertEquals(0, inventoryService.balanceOf(dmId, fxA.variant().getId()).getReserved());
        assertEquals(2, inventoryService.balanceOf(utId, fxA.variant().getId()).getReserved());
        assertFalse(
                auditLogRepository.findAll().stream()
                        .filter(
                                a ->
                                        AuditAction.ORDER_FULFILLMENT_LOCATION_CHANGED
                                                .name()
                                                .equals(a.getAction()))
                        .toList()
                        .isEmpty());

        // Move back UT -> DM so we test DM ship + return + inspection + POS block
        mockMvc.perform(
                        put("/api/v1/orders/" + orderId + "/fulfillment-location")
                                .cookie(whOrderStaff)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fulfillmentLocationId\":\"" + dmId + "\"}"))
                .andExpect(status().isOk());

        // 7. POS sale at DM cannot sell units reserved for this DM-fulfilled online order
        // DM has onHand=5, reserved=2 on fxA (available=3). Selling 4 via POS must fail!
        Cookie dmCashier =
                createAndSignIn("s4.dmcash." + suffix, AccountType.STAFF, "CASHIER", dmId, null);
        openSession(dmCashier, dmId, "0.00");
        mockMvc.perform(
                        post("/api/v1/pos/sales")
                                .cookie(dmCashier)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "pos-res-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "locationId": "%s",
                                          "lines": [{"variantId": "%s", "quantity": 4}],
                                          "payment": {"method": "CASH", "tendered": 3600.00}
                                        }
                                        """
                                                .formatted(dmId, fxA.variant().getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INSUFFICIENT_STOCK));

        // 8. Mark ready, record shipment, ship -> ONLINE_SHIPMENT movement & deduction occur at DM
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        MvcResult shpRes =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments/manual")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"courier": "PATHAO", "consignmentId": "CON-%s"}
                                                """
                                                        .formatted(suffix)))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID shipmentId =
                UUID.fromString(
                        json.readTree(shpRes.getResponse().getContentAsString())
                                .get("shipmentId")
                                .asText());

        // Cannot move fulfilment location after shipment exists
        mockMvc.perform(
                        put("/api/v1/orders/" + orderId + "/fulfillment-location")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fulfillmentLocationId\":\"" + utId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.SHIPMENT_ACTIVE));

        // Packing slip exposes Ship from: Dhanmondi
        mockMvc.perform(get("/api/v1/shipments/" + shipmentId).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fulfillmentLocationCode").value("DM"))
                .andExpect(jsonPath("$.fulfillmentLocationName").value("Dhanmondi"));

        // Mark shipment PICKED_UP -> order transitions to SHIPPED and deducts DM onHand
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/status")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"PICKED_UP\",\"reason\":\"Courier picked up"
                                                + " parcel\"}"))
                .andExpect(status().isOk());

        assertEquals(3, inventoryService.balanceOf(dmId, fxA.variant().getId()).getOnHand());
        assertEquals(0, inventoryService.balanceOf(dmId, fxA.variant().getId()).getReserved());
        assertEquals(1, inventoryService.balanceOf(whId, fxA.variant().getId()).getOnHand());
        List<StockMovement> dmMoves =
                stockMovementRepository.findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                        dmId, fxA.variant().getId());
        assertTrue(
                dmMoves.stream()
                        .anyMatch(m -> m.getMovementType() == MovementType.ONLINE_SHIPMENT));

        // 9. Refused & returned -> lands in DM inspection, resolved by DM staff
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/status")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"status\":\"RETURNING\",\"reason\":\"Customer"
                                                + " refused parcel\"}"))
                .andExpect(status().isOk());

        UUID lineAId =
                UUID.fromString(
                        json.readTree(dmDetailRes.getResponse().getContentAsString())
                                .get("lines")
                                .get(0)
                                .get("id")
                                .asText());
        UUID lineBId =
                UUID.fromString(
                        json.readTree(dmDetailRes.getResponse().getContentAsString())
                                .get("lines")
                                .get(1)
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/shipments/" + shipmentId + "/receive-return")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines": [
                                            {"orderLineId": "%s", "quantity": 2},
                                            {"orderLineId": "%s", "quantity": 1}
                                          ],
                                          "note": "Returned to DM"
                                        }
                                        """
                                                .formatted(lineAId, lineBId)))
                .andExpect(status().isOk());

        assertEquals(2, inventoryService.balanceOf(dmId, fxA.variant().getId()).getInInspection());
        assertEquals(0, inventoryService.balanceOf(whId, fxA.variant().getId()).getInInspection());

        // DM staff resolves inspection item back to DM shelf
        mockMvc.perform(
                        post("/api/v1/inventory/inspections/resolve")
                                .cookie(dmManager)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "locationId": "%s",
                                          "variantId": "%s",
                                          "quantity": 2,
                                          "outcome": "RESTOCK",
                                          "note": "Good condition"
                                        }
                                        """
                                                .formatted(dmId, fxA.variant().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onHand").value(5))
                .andExpect(jsonPath("$.inInspection").value(0));

        // 10. Cancel at branch releases at branch (not WH)
        MvcResult dmOrder2 =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName": "Cancel Branch Buyer",
                                                  "phone": "01711009977",
                                                  "address": "Dhanmondi",
                                                  "lines": [{"sku": "%s", "quantity": 1}],
                                                  "paymentMode": "COD",
                                                  "confirmNow": false
                                                }
                                                """
                                                        .formatted(fxB.variant().getSku())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID ord2Id =
                UUID.fromString(
                        json.readTree(dmOrder2.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/orders/" + ord2Id + "/confirm")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"fulfillmentLocationId\":\"" + dmId + "\"}"))
                .andExpect(status().isOk());
        assertEquals(1, inventoryService.balanceOf(dmId, fxB.variant().getId()).getReserved());

        mockMvc.perform(
                        post("/api/v1/orders/" + ord2Id + "/cancel")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"CUSTOMER_REQUESTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.releasedReservation").value(true));
        assertEquals(0, inventoryService.balanceOf(dmId, fxB.variant().getId()).getReserved());
    }

    @Test
    @DisplayName(
            "website /integration/v1/stock respects DESK_ONLY vs ALL_FLAGGED and owner-only sells_online toggle")
    void websiteStockSourcesAndSellsOnlineToggle() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        UUID dmId = locationId("DM");
        Cookie owner = signIn("owner");
        Cookie dmManager =
                createUserWithRole("s4.mgr." + suffix, AccountType.STAFF, dmId, List.of());

        String secret = "whsec_slice_d_" + suffix;
        IntegrationClient client = createIntegrationClient("SliceD Client " + suffix, secret);

        ProductFixture fx = createProductFixture("SLDS-" + suffix, "500.00", "200.00");
        addOpeningStock(whId, fx.variant().getId(), 5);
        addOpeningStock(dmId, fx.variant().getId(), 7);
        policyRepository.save(
                new InventoryPolicy(
                        UUID.randomUUID(), whId, fx.variant().getId(), 1, 10, 2, Instant.now()));
        policyRepository.save(
                new InventoryPolicy(
                        UUID.randomUUID(), dmId, fx.variant().getId(), 1, 10, 1, Instant.now()));

        // Non-owner cannot toggle sellsOnline -> 403
        mockMvc.perform(
                        post("/api/v1/locations/" + dmId + "/sells-online")
                                .cookie(dmManager)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"sellsOnline\":true}"))
                .andExpect(status().isForbidden());

        // DESK_ONLY (default): WH 5 - safety 2 = 3 (DM 7 ignored)
        mockMvc.perform(
                        signedGet(
                                "/integration/v1/stock?sku=" + fx.variant().getSku(),
                                client.getKeyId(),
                                secret))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].available").value(3));

        // Owner toggles DM sellsOnline = true (audited) and switches setting to ALL_FLAGGED
        try {
            mockMvc.perform(
                            post("/api/v1/locations/" + dmId + "/sells-online")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"sellsOnline\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sellsOnline").value(true));

            assertFalse(
                    auditLogRepository.findAll().stream()
                            .filter(
                                    a ->
                                            AuditAction.LOCATION_SELLS_ONLINE_CHANGED
                                                    .name()
                                                    .equals(a.getAction()))
                            .toList()
                            .isEmpty());

            mockMvc.perform(
                            put("/api/v1/settings")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"values":{"%s":"ALL_FLAGGED"}}
                                            """
                                                    .formatted(
                                                            SettingKey.ONLINE_STOCK_SOURCES
                                                                    .getKey())))
                    .andExpect(status().isOk());

            // ALL_FLAGGED: WH (5 - 2 = 3) + DM (7 - 1 = 6) = 9
            mockMvc.perform(
                            signedGet(
                                    "/integration/v1/stock?sku=" + fx.variant().getSku(),
                                    client.getKeyId(),
                                    secret))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items[0].available").value(9));
        } finally {
            mockMvc.perform(
                            post("/api/v1/locations/" + dmId + "/sells-online")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"sellsOnline\":false}"))
                    .andExpect(status().isOk());
            mockMvc.perform(
                            put("/api/v1/settings")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"values":{"%s":"DESK_ONLY"}}
                                            """
                                                    .formatted(
                                                            SettingKey.ONLINE_STOCK_SOURCES
                                                                    .getKey())))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName(
            "concurrency: racing last unit confirm at DM, POS sale vs confirm at DM, and confirm vs move maintain strict invariants")
    void concurrencyRacesForBranchFulfillment() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        UUID dmId = locationId("DM");
        UUID utId = locationId("UT");
        Cookie owner = signIn("owner");
        Cookie dmCashier =
                createAndSignIn("s4.rcash." + suffix, AccountType.STAFF, "CASHIER", dmId, null);
        openSession(dmCashier, dmId, "0.00");

        // Race 1: two orders confirming the LAST unit at DM -> 1 succeeds, 1 gets 409
        ProductFixture fxRace1 = createProductFixture("RC1-" + suffix, "500.00", "200.00");
        addOpeningStock(dmId, fxRace1.variant().getId(), 1);
        UUID o1 = createPendingManualOrder(owner, fxRace1.variant().getSku(), "01711220001");
        UUID o2 = createPendingManualOrder(owner, fxRace1.variant().getSku(), "01711220002");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready1 = new CountDownLatch(2);
            CountDownLatch go1 = new CountDownLatch(1);
            Future<Integer> f1 =
                    pool.submit(
                            () -> {
                                ready1.countDown();
                                go1.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                post("/api/v1/orders/" + o1 + "/confirm")
                                                        .cookie(owner)
                                                        .with(CsrfTestSupport.csrf())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"fulfillmentLocationId\":\""
                                                                        + dmId
                                                                        + "\"}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            Future<Integer> f2 =
                    pool.submit(
                            () -> {
                                ready1.countDown();
                                go1.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                post("/api/v1/orders/" + o2 + "/confirm")
                                                        .cookie(owner)
                                                        .with(CsrfTestSupport.csrf())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"fulfillmentLocationId\":\""
                                                                        + dmId
                                                                        + "\"}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            assertTrue(ready1.await(5, TimeUnit.SECONDS));
            go1.countDown();
            List<Integer> statuses1 =
                    List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            assertEquals(1, statuses1.stream().filter(s -> s == 200).count());
            assertEquals(1, statuses1.stream().filter(s -> s == 409).count());
            assertEquals(
                    1, inventoryService.balanceOf(dmId, fxRace1.variant().getId()).getReserved());

            // Race 2: POS sale vs online confirm for the LAST unit at DM -> 1 succeeds, 1 gets 409
            ProductFixture fxRace2 = createProductFixture("RC2-" + suffix, "500.00", "200.00");
            addOpeningStock(dmId, fxRace2.variant().getId(), 1);
            UUID o3 = createPendingManualOrder(owner, fxRace2.variant().getSku(), "01711220003");
            CountDownLatch ready2 = new CountDownLatch(2);
            CountDownLatch go2 = new CountDownLatch(1);
            Future<Integer> posFuture =
                    pool.submit(
                            () -> {
                                ready2.countDown();
                                go2.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                post("/api/v1/pos/sales")
                                                        .cookie(dmCashier)
                                                        .with(CsrfTestSupport.csrf())
                                                        .header(
                                                                "Idempotency-Key",
                                                                "race2-pos-" + suffix)
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                """
                                                                {
                                                                  "locationId": "%s",
                                                                  "lines": [{"variantId": "%s", "quantity": 1}],
                                                                  "payment": {"method": "CASH", "tendered": 500.00}
                                                                }
                                                                """
                                                                        .formatted(
                                                                                dmId,
                                                                                fxRace2.variant()
                                                                                        .getId())))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            Future<Integer> onlineFuture =
                    pool.submit(
                            () -> {
                                ready2.countDown();
                                go2.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                post("/api/v1/orders/" + o3 + "/confirm")
                                                        .cookie(owner)
                                                        .with(CsrfTestSupport.csrf())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"fulfillmentLocationId\":\""
                                                                        + dmId
                                                                        + "\"}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            assertTrue(ready2.await(5, TimeUnit.SECONDS));
            go2.countDown();
            int posStatus = posFuture.get(15, TimeUnit.SECONDS);
            int ordStatus = onlineFuture.get(15, TimeUnit.SECONDS);
            assertTrue(
                    (posStatus == 201 && ordStatus == 409)
                            || (posStatus == 409 && ordStatus == 200),
                    "Expected one winner and one 409 conflict, got pos="
                            + posStatus
                            + ", ord="
                            + ordStatus);

            // Race 3: confirm at WH racing location move (WH -> UT) keeps consistent state
            ProductFixture fxRace3 = createProductFixture("RC3-" + suffix, "500.00", "200.00");
            addOpeningStock(whId, fxRace3.variant().getId(), 1);
            addOpeningStock(utId, fxRace3.variant().getId(), 1);
            UUID oConfirmedWh =
                    createPendingManualOrder(owner, fxRace3.variant().getSku(), "01711220004");
            mockMvc.perform(
                            post("/api/v1/orders/" + oConfirmedWh + "/confirm")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"fulfillmentLocationId\":\"" + whId + "\"}"))
                    .andExpect(status().isOk());
            UUID oWaitingWh =
                    createPendingManualOrder(owner, fxRace3.variant().getSku(), "01711220005");

            CountDownLatch ready3 = new CountDownLatch(2);
            CountDownLatch go3 = new CountDownLatch(1);
            Future<Integer> moveFuture =
                    pool.submit(
                            () -> {
                                ready3.countDown();
                                go3.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                put("/api/v1/orders/"
                                                                + oConfirmedWh
                                                                + "/fulfillment-location")
                                                        .cookie(owner)
                                                        .with(CsrfTestSupport.csrf())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"fulfillmentLocationId\":\""
                                                                        + utId
                                                                        + "\"}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            Future<Integer> confirmRaceFuture =
                    pool.submit(
                            () -> {
                                ready3.countDown();
                                go3.await(5, TimeUnit.SECONDS);
                                return mockMvc.perform(
                                                post("/api/v1/orders/" + oWaitingWh + "/confirm")
                                                        .cookie(owner)
                                                        .with(CsrfTestSupport.csrf())
                                                        .contentType(MediaType.APPLICATION_JSON)
                                                        .content(
                                                                "{\"fulfillmentLocationId\":\""
                                                                        + whId
                                                                        + "\"}"))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus();
                            });
            assertTrue(ready3.await(5, TimeUnit.SECONDS));
            go3.countDown();
            assertEquals(200, moveFuture.get(15, TimeUnit.SECONDS));
            int cStatus = confirmRaceFuture.get(15, TimeUnit.SECONDS);
            assertTrue(cStatus == 200 || cStatus == 409);

            // Invariant at WH and UT must hold after race
            for (UUID loc : List.of(whId, utId)) {
                StockBalance b = inventoryService.balanceOf(loc, fxRace3.variant().getId());
                int reservedSum =
                        jdbcTemplate.queryForObject(
                                """
                                SELECT COALESCE(SUM(ol.quantity), 0)
                                FROM order_lines ol
                                JOIN orders o ON o.id = ol.order_id
                                WHERE COALESCE(o.fulfillment_location_id, o.location_id) = ?
                                  AND ol.variant_id = ?
                                  AND o.status IN ('CONFIRMED', 'READY_TO_SHIP')
                                """,
                                Integer.class,
                                loc,
                                fxRace3.variant().getId());
                assertEquals(reservedSum, b.getReserved());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private UUID createPendingManualOrder(Cookie actor, String sku, String phone) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName": "Race Buyer",
                                                  "phone": "%s",
                                                  "address": "Dhaka",
                                                  "lines": [{"sku": "%s", "quantity": 1}],
                                                  "paymentMode": "COD",
                                                  "confirmNow": false
                                                }
                                                """
                                                        .formatted(phone, sku)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                json.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private Cookie createUserWithRole(
            String username, AccountType accountType, UUID locationId, List<Permission> overrides)
            throws Exception {
        String rawPassword = "Pass#1234";
        Instant now = Instant.now();
        AppUser user =
                new AppUser(
                        UUID.randomUUID(),
                        username,
                        null,
                        username,
                        passwordEncoder.encode(rawPassword),
                        accountType,
                        now);
        user = userRepository.saveAndFlush(user);
        loginDirectoryService.register(user, user.getBusinessId(), now);
        assignmentRepository.saveAndFlush(
                new LocationAssignment(
                        UUID.randomUUID(),
                        user.getId(),
                        locationId,
                        accountType == AccountType.MANAGER
                                ? AssignmentType.MANAGER
                                : AssignmentType.STAFF,
                        null,
                        now));
        for (Permission p : overrides) {
            overrideRepository.saveAndFlush(
                    new UserPermissionOverride(
                            UUID.randomUUID(),
                            user.getId(),
                            p.name(),
                            PermissionResolver.OverrideEffect.ALLOW,
                            p.isLocationScoped() ? locationId : null,
                            null,
                            now));
        }
        MvcResult loginRes =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + username
                                                        + "\",\"password\":\""
                                                        + rawPassword
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie cookie = loginRes.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(cookie);
        return cookie;
    }

    private IntegrationClient createIntegrationClient(String name, String secret) {
        AppUser owner = demoOwner();
        IntegrationClient saved =
                clientRepository.saveAndFlush(
                        new IntegrationClient(
                                UUID.randomUUID(),
                                name,
                                "mk_test_" + shortId(),
                                secretCipher.encrypt(secret),
                                true,
                                owner.getId(),
                                Instant.now(),
                                null));
        integrationKeyDirectoryService.register(
                saved.getKeyId(), saved.getId(), owner.getBusinessId(), Instant.now());
        return saved;
    }

    private MockHttpServletRequestBuilder signedGet(
            String pathAndQuery, String keyId, String secret) {
        long ts = Instant.now().getEpochSecond();
        String sig = RequestSignature.computeHex(secret, ts, "");
        return get(pathAndQuery)
                .header(IntegrationAuthFilter.HEADER_KEY, keyId)
                .header(IntegrationAuthFilter.HEADER_TIMESTAMP, String.valueOf(ts))
                .header(IntegrationAuthFilter.HEADER_SIGNATURE, sig);
    }

    private static void assertNoKeysPresent(JsonNode node, Set<String> forbiddenKeys) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                assertFalse(
                        forbiddenKeys.contains(entry.getKey()),
                        "Forbidden privacy key exposed in payload: " + entry.getKey());
                assertNoKeysPresent(entry.getValue(), forbiddenKeys);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                assertNoKeysPresent(child, forbiddenKeys);
            }
        }
    }
}
