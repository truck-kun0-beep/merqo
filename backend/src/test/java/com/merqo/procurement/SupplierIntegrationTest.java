package com.merqo.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.LocationAssignmentRepository;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.ScopeTestSupport;
import com.merqo.access.UserPermissionOverride;
import com.merqo.access.UserPermissionOverrideRepository;
import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.SupplierLedgerEntry;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.tenancy.NumberService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

class SupplierIntegrationTest extends ScopeTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;
    @Autowired private PurchaseOrderLineRepository purchaseOrderLineRepository;
    @Autowired private SupplierLedgerEntryRepository ledgerEntryRepository;
    @Autowired private NumberService numberService;
    @Autowired private OpenPurchaseOrderLocationGuard openPurchaseOrderLocationGuard;

    @Test
    @DisplayName(
            "creates, updates, categorizes, links/unlinks products, replaces preferred, and rejects duplicates and PANs")
    void supplierLifecycleLinksAndPreferredRule() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Category catA = createCategory("CatA-" + suffix);
        Category catB = createCategory("CatB-" + suffix);
        ProductVariant variant = createProductAndVariant("SUP-" + suffix);

        String createBody =
                """
                {
                  "name": "Dhaka Fabrics %s",
                  "businessName": "Dhaka Fabrics Ltd",
                  "contactName": "Karim",
                  "phone": "01712345678",
                  "whatsappNumber": "",
                  "email": "karim@example.com",
                  "address": "Islampur, Dhaka",
                  "notes": "Reliable cotton supplier",
                  "paymentTermsDays": 30,
                  "categoryIds": ["%s"]
                }
                """
                        .formatted(suffix, catA.getId());

        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(createBody))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.name").value("Dhaka Fabrics " + suffix))
                        .andExpect(jsonPath("$.callUrl").value("tel:01712345678"))
                        .andExpect(jsonPath("$.whatsappUrl").value("https://wa.me/8801712345678"))
                        .andExpect(jsonPath("$.hasWhatsapp").value(true))
                        .andExpect(jsonPath("$.categories[0].id").value(catA.getId().toString()))
                        .andReturn();

        UUID supplier1Id =
                UUID.fromString(
                        objectMapper
                                .readTree(created.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Case-insensitive duplicate name rejected with 409
        mockMvc.perform(
                        post("/api/v1/suppliers")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"name":"DHAKA FABRICS %s"}
                                        """
                                                .formatted(suffix.toUpperCase())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_VALUE"));

        // Card-number-like text in notes rejected
        mockMvc.perform(
                        post("/api/v1/suppliers")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"name":"Card Test %s","notes":"Pay to 4111 1111 1111 1111"}
                                        """
                                                .formatted(suffix)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));

        // Update profile with landline (callUrl valid, whatsappUrl null)
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplier1Id)
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "name": "Dhaka Fabrics Updated %s",
                                          "businessName": "Dhaka Fabrics Ltd",
                                          "contactName": "Karim Mia",
                                          "phone": "02-9551234",
                                          "whatsappNumber": null,
                                          "paymentTermsDays": 15
                                        }
                                        """
                                                .formatted(suffix)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.callUrl").value("tel:029551234"))
                .andExpect(jsonPath("$.whatsappUrl").doesNotExist())
                .andExpect(jsonPath("$.hasWhatsapp").value(false));

        // Replace categories
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplier1Id + "/categories")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"categoryIds":["%s"]}
                                        """
                                                .formatted(catB.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(catB.getId().toString()));

        // Second supplier
        MvcResult created2 =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"name":"Narayanganj Loom %s","phone":"01812345678"}
                                                """
                                                        .formatted(suffix)))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID supplier2Id =
                UUID.fromString(
                        objectMapper
                                .readTree(created2.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Link variant to supplier 1 as preferred
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplier1Id + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierSku":"DF-01","agreedUnitCost":320.50,"leadTimeDays":5,"preferred":true}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPreferred").value(true))
                .andExpect(jsonPath("$.agreedUnitCost").value(320.50));

        // Link same variant to supplier 2 as preferred -> replaces supplier 1
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplier2Id + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierSku":"NL-01","agreedUnitCost":310.00,"leadTimeDays":3,"preferred":true}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isPreferred").value(true));

        // Verify supplier 1 is no longer preferred
        mockMvc.perform(get("/api/v1/suppliers/" + supplier1Id + "/products").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].isPreferred").value(false));

        // Unlink from supplier 1
        mockMvc.perform(
                        delete("/api/v1/suppliers/" + supplier1Id + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/suppliers/" + supplier1Id + "/products").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Restock message (with prices)
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supplier2Id + "/restock-message")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"lines":[{"variantId":"%s","quantity":12}],"includePrices":true}
                                        """
                                                .formatted(variant.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasWhatsapp").value(true))
                .andExpect(
                        jsonPath("$.whatsappUrl")
                                .value(
                                        org.hamcrest.Matchers.startsWith(
                                                "https://wa.me/8801812345678?text=")))
                .andExpect(
                        jsonPath("$.text")
                                .value(org.hamcrest.Matchers.containsString("BDT 310.00")));
    }

    @Test
    @DisplayName("hides money and ledger keys without permission and blocks agreedUnitCost writes")
    void moneyVisibilityAndPermissions() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        ProductVariant variant = createProductAndVariant("VIS-" + suffix);

        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"name":"Money Gate %s","phone":"01711112222"}
                                                """
                                                        .formatted(suffix)))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID supplierId =
                UUID.fromString(
                        objectMapper
                                .readTree(created.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplierId + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierSku":"MG-1","agreedUnitCost":450.00,"preferred":true}
                                        """))
                .andExpect(status().isOk());

        // Warehouse staff holds SUPPLIER_VIEW only (no PO_CREATE, PO_APPROVE,
        // SUPPLIER_PAYMENT_RECORD)
        Cookie warehouse = signIn("warehouse");
        MvcResult listRes =
                mockMvc.perform(get("/api/v1/suppliers").cookie(warehouse))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode listJson = objectMapper.readTree(listRes.getResponse().getContentAsString());
        for (JsonNode item : listJson) {
            assertFalse(item.has("balance"));
            assertFalse(item.has("payable"));
            assertFalse(item.has("advance"));
        }

        MvcResult detailRes =
                mockMvc.perform(get("/api/v1/suppliers/" + supplierId).cookie(warehouse))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode detailJson = objectMapper.readTree(detailRes.getResponse().getContentAsString());
        assertFalse(detailJson.has("balance"));
        assertFalse(detailJson.has("payable"));
        assertFalse(detailJson.has("advance"));

        MvcResult prodRes =
                mockMvc.perform(
                                get("/api/v1/suppliers/" + supplierId + "/products")
                                        .cookie(warehouse))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode prodJson = objectMapper.readTree(prodRes.getResponse().getContentAsString());
        assertEquals(1, prodJson.size());
        assertFalse(prodJson.get(0).has("agreedUnitCost"));

        // Restock message requested with includePrices=true as warehouse -> prices omitted
        MvcResult msgRes =
                mockMvc.perform(
                                post("/api/v1/suppliers/" + supplierId + "/restock-message")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(warehouse)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"lines":[{"variantId":"%s","quantity":5}],"includePrices":true}
                                                """
                                                        .formatted(variant.getId())))
                        .andExpect(status().isOk())
                        .andReturn();
        String msgText =
                objectMapper
                        .readTree(msgRes.getResponse().getContentAsString())
                        .get("text")
                        .asText();
        assertFalse(msgText.contains("BDT"));
        assertFalse(msgText.contains("450"));

        // Warehouse cannot create suppliers
        assertForbidden(
                mockMvc.perform(
                        post("/api/v1/suppliers")
                                .with(CsrfTestSupport.csrf())
                                .cookie(warehouse)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Blocked\"}")));

        // Cashier and manager-dm lack SUPPLIER_VIEW -> 403
        assertForbidden(mockMvc.perform(get("/api/v1/suppliers").cookie(signIn("cashier"))));
        assertForbidden(mockMvc.perform(get("/api/v1/suppliers").cookie(signIn("manager-dm"))));

        // Session-less -> 401
        mockMvc.perform(get("/api/v1/suppliers")).andExpect(status().isUnauthorized());

        // Staff with SUPPLIER_VIEW + SUPPLIER_MANAGE (no money permission) cannot set
        // agreedUnitCost
        Cookie supMgr =
                createAndSignInStaff(
                        "supmgr_" + suffix,
                        List.of(Permission.SUPPLIER_VIEW, Permission.SUPPLIER_MANAGE));
        assertForbidden(
                mockMvc.perform(
                        put("/api/v1/suppliers/" + supplierId + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(supMgr)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"supplierSku\":\"MG-2\",\"agreedUnitCost\":999.00}")));

        // Can update supplierSku without wiping existing agreedUnitCost
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supplierId + "/products/" + variant.getId())
                                .with(CsrfTestSupport.csrf())
                                .cookie(supMgr)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"supplierSku\":\"MG-2\",\"preferred\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.supplierSku").value("MG-2"));

        mockMvc.perform(get("/api/v1/suppliers/" + supplierId + "/products").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].agreedUnitCost").value(450.00));
    }

    @Test
    @DisplayName(
            "enforces supplier deactivation guards, variant deactivation guard, and location deactivation guard")
    void deactivationGuards() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        ProductVariant variant = createProductAndVariant("GRD-" + suffix);
        Location uttara = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        AppUser ownerUser = userRepository.findByUsernameIgnoreCase("owner").orElseThrow();

        // Supplier 1 with non-zero ledger balance
        MvcResult s1Res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"name":"Balance Guard %s"}
                                                """
                                                        .formatted(suffix)))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID s1Id =
                UUID.fromString(
                        objectMapper
                                .readTree(s1Res.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        long seq = numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER);
        ledgerEntryRepository.save(
                new SupplierLedgerEntry(
                        UUID.randomUUID(),
                        String.format("LED-TST-%06d", seq),
                        s1Id,
                        LedgerEntryType.OPENING_PAYABLE,
                        new BigDecimal("1000.00"),
                        LocalDate.of(2026, 11, 20),
                        null,
                        null,
                        null,
                        null,
                        "Opening test",
                        null,
                        null,
                        ownerUser.getId(),
                        Instant.now()));

        // Owner sees SUPPLIER_HAS_BALANCE
        mockMvc.perform(
                        post("/api/v1/suppliers/" + s1Id + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SUPPLIER_HAS_BALANCE"));

        // User with SUPPLIER_MANAGE but without ledger visibility gets generic CONFLICT (no balance
        // leak)
        Cookie supMgr =
                createAndSignInStaff(
                        "noguard_" + suffix,
                        List.of(Permission.SUPPLIER_VIEW, Permission.SUPPLIER_MANAGE));
        MvcResult nonLedgerDeact =
                mockMvc.perform(
                                post("/api/v1/suppliers/" + s1Id + "/deactivate")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(supMgr))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value("CONFLICT"))
                        .andReturn();
        assertFalse(
                nonLedgerDeact
                        .getResponse()
                        .getContentAsString()
                        .toLowerCase()
                        .contains("balance"));

        // Supplier 2 with open PO -> SUPPLIER_HAS_OPEN_ORDERS; variant & location guards fire too
        MvcResult s2Res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"name":"PO Guard %s"}
                                                """
                                                        .formatted(suffix)))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID s2Id =
                UUID.fromString(
                        objectMapper
                                .readTree(s2Res.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        long poSeq = numberService.next(NumberService.PO_NUMBER);
        PurchaseOrder po =
                new PurchaseOrder(
                        UUID.randomUUID(),
                        String.format("PO-GRD-%06d", poSeq),
                        s2Id,
                        uttara.getId(),
                        "Open PO guard",
                        null,
                        PurchaseOrder.Source.MANUAL,
                        ownerUser.getId(),
                        Instant.now());
        po.markApproved(ownerUser.getId(), Instant.now());
        purchaseOrderRepository.save(po);
        purchaseOrderLineRepository.save(
                new PurchaseOrderLine(
                        UUID.randomUUID(),
                        po.getId(),
                        variant.getId(),
                        "Guard Product",
                        variant.getSku(),
                        null,
                        null,
                        null,
                        5,
                        new BigDecimal("100.00"),
                        0));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + s2Id + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("SUPPLIER_HAS_OPEN_ORDERS"));

        // Variant deactivation guard blocks deactivating variant on open PO
        mockMvc.perform(
                        post("/api/v1/catalog/variants/" + variant.getId() + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("VARIANT_IN_USE"));

        // Location deactivation guard blocks deactivating destination of open PO
        assertFalse(openPurchaseOrderLocationGuard.check(uttara).allowed());
        mockMvc.perform(
                        post("/api/v1/locations/" + uttara.getId() + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("LOCATION_IN_USE"));

        // Clean up open PO to terminal CANCELLED so Uttara stays clean for other tests
        po.markCancelled("Test cleanup", Instant.now());
        purchaseOrderRepository.save(po);
        assertTrue(openPurchaseOrderLocationGuard.check(uttara).allowed());

        // Now supplier 2 can be deactivated and reactivated
        mockMvc.perform(
                        post("/api/v1/suppliers/" + s2Id + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + s2Id + "/activate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(true));
    }

    private Category createCategory(String name) {
        return categoryRepository.save(new Category(UUID.randomUUID(), name, null, Instant.now()));
    }

    private ProductVariant createProductAndVariant(String code) {
        Instant now = Instant.now();
        Product product =
                productRepository.save(
                        new Product(UUID.randomUUID(), code, "Product " + code, null, null, now));
        ProductVariant variant =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                product.getId(),
                                code + "-BLK-M",
                                "Black",
                                "M",
                                null,
                                new BigDecimal("799.00"),
                                now));
        barcodeRepository.save(
                new VariantBarcode(
                        UUID.randomUUID(),
                        "880" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        variant.getId(),
                        VariantBarcode.Kind.PRIMARY,
                        now,
                        null));
        return variant;
    }

    private Cookie createAndSignInStaff(String username, List<Permission> permissions)
            throws Exception {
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

        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        assignmentRepository.save(
                new LocationAssignment(
                        UUID.randomUUID(),
                        user.getId(),
                        wh.getId(),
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
