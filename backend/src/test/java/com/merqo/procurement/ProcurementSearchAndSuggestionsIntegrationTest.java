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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.EffectivePermissions;
import com.merqo.access.LocationAssignment;
import com.merqo.access.LocationAssignmentRepository;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.ScopeTestSupport;
import com.merqo.access.UserPermissionOverride;
import com.merqo.access.UserPermissionOverrideRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.InventoryPolicy;
import com.merqo.inventory.InventoryPolicyRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

class ProcurementSearchAndSuggestionsIntegrationTest extends ScopeTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private ReceivingService receivingService;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private InventoryPolicyRepository policyRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName(
            "search-by-product matches code/name/SKU/barcode, ranks suppliers with stats/rise flag/listed-last, and hides money keys when unauthorized")
    void searchByProductStatsOrderingAndPrivacy() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();

        String prodCode = "SRCH-" + suffix;
        String barcode = "8809" + suffix.replaceAll("[^0-9a-f]", "1").substring(0, 8);
        Product product =
                productRepository.save(
                        new Product(
                                UUID.randomUUID(),
                                prodCode,
                                "Royal Panjabi " + suffix,
                                null,
                                null,
                                Instant.now()));
        ProductVariant variant =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                product.getId(),
                                "RP-" + suffix + "-L",
                                "Ivory",
                                "L",
                                null,
                                new BigDecimal("1800.00"),
                                Instant.now()));
        barcodeRepository.save(
                new VariantBarcode(
                        UUID.randomUUID(),
                        barcode,
                        variant.getId(),
                        VariantBarcode.Kind.PRIMARY,
                        Instant.now(),
                        null));

        UUID sup1 = createSupplier(owner, "Alpha Textiles " + suffix);
        UUID sup2 = createSupplier(owner, "Beta Garments " + suffix);
        UUID supLinkedOnly = createSupplier(owner, "Gamma ListedOnly " + suffix);

        // Link supLinkedOnly with agreed cost (never purchased -> must appear LAST)
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supLinkedOnly + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierSku":"GAM-01","agreedUnitCost":500.00,"preferred":false}
                                        """))
                .andExpect(status().isOk());

        AppUser ownerUser = userRepository.findByUsernameIgnoreCase("owner").orElseThrow();
        AccessContext ownerCtx =
                new AccessContext(
                        ownerUser.getId(),
                        ownerUser.getUsername(),
                        AccountType.OWNER,
                        EffectivePermissions.forOwner(),
                        java.util.Set.of(),
                        false);

        Instant now = Instant.now();
        // Sup1: 10 units @ 400 (30d ago), then 20 units @ 500 (5d ago) -> weightedAvg =
        // (4000+10000)/30 = 466.67,
        // lastPriceChangePercent = +25.00, priceRiseFlag = true (>10%)
        receivingService.quickPurchaseInternal(
                ownerCtx,
                new ReceivingService.QuickPurchaseInput(
                        sup1,
                        wh.getId(),
                        null,
                        null,
                        "Sup1 older",
                        List.of(
                                new ReceivingService.QuickPurchaseLineInput(
                                        variant.getId(), 10, new BigDecimal("400.00")))),
                "srch-s1-1-" + suffix,
                now.minus(30, ChronoUnit.DAYS),
                null);
        receivingService.quickPurchaseInternal(
                ownerCtx,
                new ReceivingService.QuickPurchaseInput(
                        sup1,
                        wh.getId(),
                        null,
                        null,
                        "Sup1 newer",
                        List.of(
                                new ReceivingService.QuickPurchaseLineInput(
                                        variant.getId(), 20, new BigDecimal("500.00")))),
                "srch-s1-2-" + suffix,
                now.minus(5, ChronoUnit.DAYS),
                null);

        // Sup2: 5 units @ 450 (2d ago — more recent than Sup1!)
        receivingService.quickPurchaseInternal(
                ownerCtx,
                new ReceivingService.QuickPurchaseInput(
                        sup2,
                        wh.getId(),
                        null,
                        null,
                        "Sup2 newest",
                        List.of(
                                new ReceivingService.QuickPurchaseLineInput(
                                        variant.getId(), 5, new BigDecimal("450.00")))),
                "srch-s2-1-" + suffix,
                now.minus(2, ChronoUnit.DAYS),
                null);

        // Minimum query length (<2) rejected
        mockMvc.perform(get("/api/v1/suppliers/search-by-product?q=a").cookie(owner))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Search by product code, name, SKU, and exact barcode
        for (String q : List.of(prodCode, "Royal Panjabi " + suffix, "RP-" + suffix, barcode)) {
            MvcResult res =
                    mockMvc.perform(get("/api/v1/suppliers/search-by-product?q=" + q).cookie(owner))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.variants.length()").value(1))
                            .andReturn();
            JsonNode suppliers =
                    objectMapper
                            .readTree(res.getResponse().getContentAsString())
                            .get("variants")
                            .get(0)
                            .get("suppliers");
            assertEquals(3, suppliers.size());
            // Sorted: Sup2 (2d ago), then Sup1 (5d ago), then SupLinkedOnly (listed, not yet
            // purchased)
            assertEquals(sup2.toString(), suppliers.get(0).get("supplierId").asText());
            assertEquals(450.00, suppliers.get(0).get("lastUnitCost").asDouble(), 0.001);
            assertEquals(sup1.toString(), suppliers.get(1).get("supplierId").asText());
            assertEquals(500.00, suppliers.get(1).get("lastUnitCost").asDouble(), 0.001);
            assertEquals(400.00, suppliers.get(1).get("minUnitCost").asDouble(), 0.001);
            assertEquals(500.00, suppliers.get(1).get("maxUnitCost").asDouble(), 0.001);
            assertEquals(466.67, suppliers.get(1).get("weightedAverageCost").asDouble(), 0.001);
            assertEquals(30, suppliers.get(1).get("totalQuantity").asInt());
            assertEquals(2, suppliers.get(1).get("purchaseCount").asInt());
            assertEquals(25.00, suppliers.get(1).get("lastPriceChangePercent").asDouble(), 0.001);
            assertTrue(suppliers.get(1).get("priceRiseFlag").asBoolean());

            assertEquals(supLinkedOnly.toString(), suppliers.get(2).get("supplierId").asText());
            assertEquals("listed, not yet purchased", suppliers.get(2).get("statusLabel").asText());
        }

        // User with SUPPLIER_VIEW only (no money permission): all money keys absent via Jackson
        Cookie viewOnly =
                createAndSignInStaff(
                        "srchview_" + suffix, wh.getId(), List.of(Permission.SUPPLIER_VIEW));
        MvcResult noMoneyRes =
                mockMvc.perform(
                                get("/api/v1/suppliers/search-by-product?q=" + prodCode)
                                        .cookie(viewOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode noMoneySup =
                objectMapper
                        .readTree(noMoneyRes.getResponse().getContentAsString())
                        .get("variants")
                        .get(0)
                        .get("suppliers");
        for (JsonNode s : noMoneySup) {
            assertFalse(s.has("lastUnitCost"));
            assertFalse(s.has("minUnitCost"));
            assertFalse(s.has("maxUnitCost"));
            assertFalse(s.has("weightedAverageCost"));
            assertFalse(s.has("agreedUnitCost"));
            assertFalse(s.has("lastPriceChangePercent"));
            assertFalse(s.has("priceRiseFlag"));
        }

        // Variant purchase history & trend (oldest to newest) + supplier filter
        MvcResult histRes =
                mockMvc.perform(
                                get("/api/v1/catalog/variants/"
                                                + variant.getId()
                                                + "/purchase-history?supplierId="
                                                + sup1)
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.items.length()").value(2))
                        .andExpect(jsonPath("$.stats.weightedAverageCost").value(466.67))
                        .andExpect(jsonPath("$.trend.length()").value(2))
                        .andReturn();
        JsonNode histJson = objectMapper.readTree(histRes.getResponse().getContentAsString());
        // Items newest first (500 then 400); trend oldest to newest (400 then 500)
        assertEquals(500.00, histJson.get("items").get(0).get("unitCost").asDouble(), 0.001);
        assertEquals(25.00, histJson.get("items").get(0).get("changePercent").asDouble(), 0.001);
        assertTrue(histJson.get("items").get(0).get("priceRiseFlag").asBoolean());
        assertEquals(400.00, histJson.get("trend").get(0).get("unitCost").asDouble(), 0.001);
        assertEquals(500.00, histJson.get("trend").get(1).get("unitCost").asDouble(), 0.001);

        // Without money visibility, stats and trend and row unitCost are absent
        MvcResult noMoneyHist =
                mockMvc.perform(
                                get("/api/v1/catalog/variants/"
                                                + variant.getId()
                                                + "/purchase-history")
                                        .cookie(viewOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode noMoneyHistJson =
                objectMapper.readTree(noMoneyHist.getResponse().getContentAsString());
        assertFalse(noMoneyHistJson.has("stats"));
        assertFalse(noMoneyHistJson.has("trend"));
        assertFalse(noMoneyHistJson.get("items").get(0).has("unitCost"));
        assertFalse(noMoneyHistJson.get("items").get(0).has("changePercent"));
        assertFalse(noMoneyHistJson.get("items").get(0).has("priceRiseFlag"));

        // Supplier purchase history with product search filter
        mockMvc.perform(
                        get("/api/v1/suppliers/" + sup1 + "/purchase-history?q=" + prodCode)
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.stats.totalQuantity").value(30));
    }

    @Test
    @DisplayName(
            "restock suggestions account for on-order quantity, group by supplier, enforce location scope, and procurement summary gates ledger count")
    void restockSuggestionsAndSummary() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();

        Product prod =
                productRepository.save(
                        new Product(
                                UUID.randomUUID(),
                                "RST-" + suffix,
                                "Restock Item " + suffix,
                                null,
                                null,
                                Instant.now()));
        ProductVariant varNeedsRestock =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                prod.getId(),
                                "RST-NEED-" + suffix,
                                "Blue",
                                "M",
                                null,
                                new BigDecimal("500.00"),
                                Instant.now()));
        ProductVariant varCoveredByPo =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                prod.getId(),
                                "RST-COVR-" + suffix,
                                "Red",
                                "M",
                                null,
                                new BigDecimal("500.00"),
                                Instant.now()));
        barcodeRepository.save(
                new VariantBarcode(
                        UUID.randomUUID(),
                        "881" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        varNeedsRestock.getId(),
                        VariantBarcode.Kind.PRIMARY,
                        Instant.now(),
                        null));
        barcodeRepository.save(
                new VariantBarcode(
                        UUID.randomUUID(),
                        "882" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        varCoveredByPo.getId(),
                        VariantBarcode.Kind.PRIMARY,
                        Instant.now(),
                        null));

        // Policies at WH: reorderPoint=5, targetStock=12
        policyRepository.save(
                new InventoryPolicy(
                        UUID.randomUUID(),
                        wh.getId(),
                        varNeedsRestock.getId(),
                        5,
                        12,
                        0,
                        Instant.now()));
        policyRepository.save(
                new InventoryPolicy(
                        UUID.randomUUID(),
                        wh.getId(),
                        varCoveredByPo.getId(),
                        5,
                        12,
                        0,
                        Instant.now()));

        UUID sup = createSupplier(owner, "Restock Sup " + suffix);
        // Link varNeedsRestock to sup as preferred with agreed cost 220.00
        mockMvc.perform(
                        put("/api/v1/suppliers/" + sup + "/products/" + varNeedsRestock.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"agreedUnitCost\":220.00,\"preferred\":true}"))
                .andExpect(status().isOk());

        // Create & approve a PO for 6 units of varCoveredByPo at WH (onOrder=6 > reorderPoint=5 ->
        // covered!)
        MvcResult poRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "supplierId": "%s",
                                                  "destinationLocationId": "%s",
                                                  "lines": [{"variantId": "%s", "quantity": 6, "unitCost": 220.00}]
                                                }
                                                """
                                                        .formatted(
                                                                sup,
                                                                wh.getId(),
                                                                varCoveredByPo.getId())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID poId =
                UUID.fromString(
                        objectMapper
                                .readTree(poRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());

        // Restock suggestions at WH: varNeedsRestock suggestedQty = 12 - 0 = 12 under sup;
        // varCoveredByPo absent!
        MvcResult sugRes =
                mockMvc.perform(
                                get("/api/v1/procurement/restock-suggestions?locationId="
                                                + wh.getId())
                                        .cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode sugJson = objectMapper.readTree(sugRes.getResponse().getContentAsString());
        boolean foundNeeded = false;
        boolean foundCovered = false;
        for (JsonNode group : sugJson.get("groups")) {
            for (JsonNode item : group.get("items")) {
                String vId = item.get("variantId").asText();
                if (vId.equals(varNeedsRestock.getId().toString())) {
                    foundNeeded = true;
                    assertEquals(12, item.get("suggestedQuantity").asInt());
                    assertEquals(sup.toString(), group.get("supplierId").asText());
                    assertEquals(220.00, item.get("lastUnitCost").asDouble(), 0.001);
                }
                if (vId.equals(varCoveredByPo.getId().toString())) {
                    foundCovered = true;
                }
            }
        }
        assertTrue(foundNeeded);
        assertFalse(foundCovered);

        // Scope enforcement: WH staff with PO_CREATE + INVENTORY_VIEW@WH gets 404 on DM
        Cookie whStaff =
                createAndSignInStaff(
                        "rst_" + suffix,
                        wh.getId(),
                        List.of(Permission.PO_CREATE, Permission.INVENTORY_VIEW));
        mockMvc.perform(
                        get("/api/v1/procurement/restock-suggestions?locationId=" + wh.getId())
                                .cookie(whStaff))
                .andExpect(status().isOk());
        assertOutOfScope(
                mockMvc.perform(
                        get("/api/v1/procurement/restock-suggestions?locationId=" + dm.getId())
                                .cookie(whStaff)));

        // Procurement summary: whStaff has PO_CREATE (sees drafts, openOrders,
        // receivableAtMyLocations) but NOT ledger -> no suppliersOverdue
        MvcResult sumNoLedger =
                mockMvc.perform(get("/api/v1/procurement/summary").cookie(whStaff))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode sumJson = objectMapper.readTree(sumNoLedger.getResponse().getContentAsString());
        assertTrue(sumJson.has("drafts"));
        assertTrue(sumJson.has("openOrders"));
        assertFalse(sumJson.has("suppliersOverdue"));

        // Owner sees suppliersOverdue too
        MvcResult sumOwner =
                mockMvc.perform(get("/api/v1/procurement/summary").cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn();
        assertTrue(
                objectMapper
                        .readTree(sumOwner.getResponse().getContentAsString())
                        .has("suppliersOverdue"));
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
                                                {"name":"%s","phone":"01712345678"}
                                                """
                                                        .formatted(name)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private Cookie createAndSignInStaff(
            String username, UUID locationId, List<Permission> permissions) throws Exception {
        Instant now = Instant.now();
        String rawPassword = "TestPass123!@#";
        AppUser user =
                new AppUser(
                        UUID.randomUUID(),
                        username,
                        username + "@example.com",
                        username,
                        passwordEncoder.encode(rawPassword),
                        AccountType.STAFF,
                        now);
        user.setMustChangePassword(false);
        user = userRepository.save(user);
        loginDirectoryService.register(user, user.getBusinessId(), user.getCreatedAt());

        assignmentRepository.save(
                new LocationAssignment(
                        UUID.randomUUID(),
                        user.getId(),
                        locationId,
                        AssignmentType.STAFF,
                        null,
                        now));

        for (Permission p : permissions) {
            overrideRepository.save(
                    new UserPermissionOverride(
                            UUID.randomUUID(),
                            user.getId(),
                            p.name(),
                            PermissionResolver.OverrideEffect.ALLOW,
                            null,
                            null,
                            now));
        }

        MvcResult login =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"identifier":"%s","password":"%s"}
                                                """
                                                        .formatted(username, rawPassword)))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie cookie = login.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(cookie);
        return cookie;
    }
}
