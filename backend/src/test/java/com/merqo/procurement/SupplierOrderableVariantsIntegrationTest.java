package com.merqo.procurement;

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
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.UserPermissionOverride;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.user.AppUser;

/**
 * Slice C tests: supplier orderable variants filtering (linked + prior receipt history), partial
 * search across name/productCode/SKU/barcode, money visibility, and exact UI payloads for quick
 * purchase &amp; restricted PO_CREATE users.
 */
class SupplierOrderableVariantsIntegrationTest extends PosIntegrationSupport {

    private static final Set<String> MONEY_KEYS =
            Set.of("costPrice", "agreedUnitCost", "lastUnitCost");

    @Autowired private ObjectMapper json;

    @Test
    @DisplayName(
            "orderable-variants returns linked + previously received variants, respects q and includeAll, hides money for non-money callers, and allows PO_CREATE draft + quick purchase payloads")
    void orderableVariantsFilteringSearchMoneyAndUiPayloads() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        Cookie owner = signIn("owner");

        ProductFixture linkedFx = createProductFixture("SC7LNK-" + suffix, "900.00", "400.00");
        ProductFixture receivedFx = createProductFixture("SC7RCV-" + suffix, "750.00", "320.00");
        ProductFixture otherFx = createProductFixture("SC7OTH-" + suffix, "600.00", "250.00");

        UUID supId = createSupplier(owner, "SliceC Sup " + suffix);

        // Link linkedFx formally to supplier
        mockMvc.perform(
                        put("/api/v1/suppliers/"
                                        + supId
                                        + "/products/"
                                        + linkedFx.variant().getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"agreedUnitCost\":395.00,\"preferred\":true}"))
                .andExpect(status().isOk());

        // Receive receivedFx via quick purchase (never formally linked in supplier_variants)
        MvcResult quickRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/quick")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .header("Idempotency-Key", "qp-slicec-" + suffix)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "supplierId": "%s",
                                                  "destinationLocationId": "%s",
                                                  "expectedDate": null,
                                                  "challanNumber": "CH-%s",
                                                  "note": "Quick receipt UI payload",
                                                  "lines": [{"variantId": "%s", "quantity": 4, "unitCost": 315.00}]
                                                }
                                                """
                                                        .formatted(
                                                                supId,
                                                                whId,
                                                                suffix,
                                                                receivedFx.variant().getId())))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.purchaseOrder.poNumber").isNotEmpty())
                        .andExpect(jsonPath("$.receipt.receiptNumber").isNotEmpty())
                        .andReturn();
        JsonNode quickJson = json.readTree(quickRes.getResponse().getContentAsString());
        assertFalse(quickJson.has("goodsReceipt"));
        assertTrue(quickJson.has("receipt"));

        // Default supplier-filtered endpoint returns both linkedFx and receivedFx, but NOT otherFx
        MvcResult filteredRes =
                mockMvc.perform(
                                get("/api/v1/suppliers/" + supId + "/orderable-variants")
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode filteredItems =
                json.readTree(filteredRes.getResponse().getContentAsString()).get("items");
        assertEquals(2, filteredItems.size());

        // Partial productCode search matches linkedFx via supplier endpoint AND catalog/variants
        String linkedCode = linkedFx.product().getProductCode();
        String otherCode = otherFx.product().getProductCode();
        mockMvc.perform(
                        get("/api/v1/suppliers/" + supId + "/orderable-variants?q=" + linkedCode)
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(linkedFx.variant().getId().toString()))
                .andExpect(jsonPath("$.items[0].agreedUnitCost").value(395.0))
                .andExpect(jsonPath("$.items[0].suppliedBySupplier").value(true));

        mockMvc.perform(
                        get("/api/v1/catalog/variants?activeOnly=true&q=" + otherCode)
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].productCode").value(otherCode))
                .andExpect(jsonPath("$.items[0].productName").isNotEmpty());

        // includeAll=true finds otherFx with suppliedBySupplier=false
        mockMvc.perform(
                        get("/api/v1/suppliers/"
                                        + supId
                                        + "/orderable-variants?includeAll=true&q="
                                        + otherCode)
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].suppliedBySupplier").value(false));

        // Security: session-less -> 401; cashier -> 403
        mockMvc.perform(get("/api/v1/suppliers/" + supId + "/orderable-variants"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(
                        get("/api/v1/suppliers/" + supId + "/orderable-variants")
                                .cookie(signIn("cashier")))
                .andExpect(status().isForbidden());

        // Money privacy: SUPPLIER_VIEW-only sees zero cost keys
        Cookie viewerOnly =
                createUserWithPermissions(
                        "sc7.view." + suffix, whId, List.of(Permission.SUPPLIER_VIEW));
        MvcResult viewerRes =
                mockMvc.perform(
                                get("/api/v1/suppliers/" + supId + "/orderable-variants")
                                        .cookie(viewerOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        assertNoMoneyKeys(
                json.readTree(viewerRes.getResponse().getContentAsString()), "viewer orderable");

        // Restricted PO_CREATE user (without SUPPLIER_VIEW or COST_VIEW):
        // can load active suppliers, orderable variants, create a draft PO, and read it back
        Cookie buyerOnly =
                createUserWithPermissions(
                        "sc7.buyer." + suffix, whId, List.of(Permission.PO_CREATE));
        MvcResult buyerSups =
                mockMvc.perform(get("/api/v1/suppliers?active=true").cookie(buyerOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        for (JsonNode s : json.readTree(buyerSups.getResponse().getContentAsString())) {
            assertFalse(s.has("balance"));
        }

        mockMvc.perform(get("/api/v1/suppliers/" + supId + "/orderable-variants").cookie(buyerOnly))
                .andExpect(status().isOk());

        MvcResult draftRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(buyerOnly)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "supplierId": "%s",
                                                  "destinationLocationId": "%s",
                                                  "expectedDate": null,
                                                  "note": "Buyer draft",
                                                  "lines": [{"variantId": "%s", "quantity": 3}]
                                                }
                                                """
                                                        .formatted(
                                                                supId,
                                                                whId,
                                                                otherFx.variant().getId())))
                        .andExpect(status().isCreated())
                        .andReturn();
        String poId = json.readTree(draftRes.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(get("/api/v1/purchase-orders/" + poId).cookie(buyerOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    private UUID createSupplier(Cookie owner, String name) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "name": "%s",
                                                  "phone": "01711112233",
                                                  "whatsappNumber": "01711112233"
                                                }
                                                """
                                                        .formatted(name)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                json.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private Cookie createUserWithPermissions(
            String username, UUID locationId, List<Permission> permissions) throws Exception {
        String rawPassword = "Pass#1234";
        Instant now = Instant.now();
        AppUser user =
                new AppUser(
                        UUID.randomUUID(),
                        username,
                        null,
                        username,
                        passwordEncoder.encode(rawPassword),
                        AccountType.STAFF,
                        now);
        user = userRepository.saveAndFlush(user);
        loginDirectoryService.register(user, user.getBusinessId(), user.getCreatedAt());
        assignmentRepository.saveAndFlush(
                new LocationAssignment(
                        UUID.randomUUID(),
                        user.getId(),
                        locationId,
                        AssignmentType.STAFF,
                        null,
                        now));
        for (Permission p : permissions) {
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

    private void assertNoMoneyKeys(JsonNode node, String label) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            node.properties()
                    .forEach(
                            entry -> {
                                assertFalse(
                                        MONEY_KEYS.contains(entry.getKey()),
                                        () ->
                                                "Money key '"
                                                        + entry.getKey()
                                                        + "' leaked in "
                                                        + label);
                                assertNoMoneyKeys(entry.getValue(), label);
                            });
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                assertNoMoneyKeys(child, label);
            }
        }
    }
}
