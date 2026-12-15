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
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.settings.SettingKey;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

class PurchaseOrderIntegrationTest extends ScopeTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;

    @Test
    @DisplayName(
            "draft create/edit, lock after approval, mark-sent, cancel, message, and status history")
    void lifecycleEditLockCancelAndMessage() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        ProductVariant variant = createProductAndVariant("PO-" + suffix);

        // Supplier with no WhatsApp number (landline)
        UUID landlineSupplierId =
                createSupplier(owner, "Landline Sup " + suffix, "02-9550001", null);
        // Supplier with mobile WhatsApp
        UUID mobileSupplierId =
                createSupplier(owner, "Mobile Sup " + suffix, "01712345678", "01712345678");

        // Inactive supplier cannot get a PO
        mockMvc.perform(
                        post("/api/v1/suppliers/" + landlineSupplierId + "/deactivate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());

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
                                          "lines": [{"variantId": "%s", "quantity": 5, "unitCost": 100.00}]
                                        }
                                        """
                                                .formatted(
                                                        landlineSupplierId,
                                                        wh.getId(),
                                                        variant.getId())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("SUPPLIER_INACTIVE"));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + landlineSupplierId + "/activate")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());

        // Create draft without unitCost -> defaults to 0 with warning
        MvcResult draftRes =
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
                                                  "note": "Initial draft",
                                                  "lines": [{"variantId": "%s", "quantity": 10}]
                                                }
                                                """
                                                        .formatted(
                                                                mobileSupplierId,
                                                                wh.getId(),
                                                                variant.getId())))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("DRAFT"))
                        .andExpect(jsonPath("$.totalAmount").value(0.00))
                        .andExpect(jsonPath("$.warnings.length()").value(1))
                        .andReturn();
        UUID poId =
                UUID.fromString(
                        objectMapper
                                .readTree(draftRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Edit draft
        mockMvc.perform(
                        put("/api/v1/purchase-orders/" + poId)
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "supplierId": "%s",
                                          "destinationLocationId": "%s",
                                          "note": "Updated draft",
                                          "lines": [{"variantId": "%s", "quantity": 20, "unitCost": 250.00}]
                                        }
                                        """
                                                .formatted(
                                                        mobileSupplierId,
                                                        wh.getId(),
                                                        variant.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuantityOrdered").value(20))
                .andExpect(jsonPath("$.totalAmount").value(5000.00));

        // Owner approves own draft -> allowed
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // Editing after approval refused with PO_NOT_EDITABLE
        mockMvc.perform(
                        put("/api/v1/purchase-orders/" + poId)
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "supplierId": "%s",
                                          "destinationLocationId": "%s",
                                          "lines": [{"variantId": "%s", "quantity": 25, "unitCost": 250.00}]
                                        }
                                        """
                                                .formatted(
                                                        mobileSupplierId,
                                                        wh.getId(),
                                                        variant.getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("PO_NOT_EDITABLE"));

        // Message with and without prices
        mockMvc.perform(
                        get("/api/v1/purchase-orders/" + poId + "/message?includePrices=true")
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasWhatsapp").value(true))
                .andExpect(
                        jsonPath("$.text")
                                .value(org.hamcrest.Matchers.containsString("BDT 250.00")))
                .andExpect(
                        jsonPath("$.whatsappUrl")
                                .value(
                                        org.hamcrest.Matchers.startsWith(
                                                "https://wa.me/8801712345678?text=")));

        mockMvc.perform(
                        get("/api/v1/purchase-orders/" + poId + "/message?includePrices=false")
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.text")
                                .value(
                                        org.hamcrest.Matchers.not(
                                                org.hamcrest.Matchers.containsString("BDT"))));

        // Mark sent
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/mark-sent")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"via\":\"WHATSAPP\",\"note\":\"Sent to Karim\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.sentVia").value("WHATSAPP"));

        // Cancel without reason refused with REASON_REQUIRED
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/cancel")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("REASON_REQUIRED"));

        // Cancel with reason
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/cancel")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Supplier out of stock\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.statusHistory.length()").value(4));

        // Message on cancelled PO refused
        mockMvc.perform(get("/api/v1/purchase-orders/" + poId + "/message").cookie(owner))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TRANSITION"));

        // Supplier with no WhatsApp number returns null whatsappUrl and hasWhatsapp=false
        MvcResult landlinePo =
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
                                                  "lines": [{"variantId": "%s", "quantity": 4, "unitCost": 100.00}]
                                                }
                                                """
                                                        .formatted(
                                                                landlineSupplierId,
                                                                wh.getId(),
                                                                variant.getId())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID landlinePoId =
                UUID.fromString(
                        objectMapper
                                .readTree(landlinePo.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        mockMvc.perform(get("/api/v1/purchase-orders/" + landlinePoId + "/message").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasWhatsapp").value(false))
                .andExpect(jsonPath("$.whatsappUrl").doesNotExist())
                .andExpect(jsonPath("$.callUrl").value("tel:029550001"));

        // Cancel cannot happen after partial receipt
        PurchaseOrder entity = purchaseOrderRepository.findById(landlinePoId).orElseThrow();
        entity.markApproved(entity.getCreatedBy(), Instant.now());
        entity.applyReceivingStatus(PurchaseOrderStatus.PARTIALLY_RECEIVED, Instant.now());
        purchaseOrderRepository.save(entity);

        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + landlinePoId + "/cancel")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Too late\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TRANSITION"));

        // Clean up so variant stays clean
        entity.markClosedShort("Test cleanup", Instant.now());
        purchaseOrderRepository.save(entity);
    }

    @Test
    @DisplayName(
            "enforces approval policy (self-approval blocked unless owner or setting disabled)")
    void approvalPolicyAndSettingToggle() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        ProductVariant variant = createProductAndVariant("POL-" + suffix);
        UUID supplierId = createSupplier(owner, "Policy Sup " + suffix, "01722223333", null);

        Cookie creatorAndApprover =
                createAndSignInStaff(
                        "pocreate_" + suffix,
                        wh.getId(),
                        List.of(
                                Permission.SUPPLIER_VIEW,
                                Permission.PO_CREATE,
                                Permission.PO_APPROVE));
        Cookie secondApprover =
                createAndSignInStaff(
                        "poapprove_" + suffix,
                        wh.getId(),
                        List.of(Permission.SUPPLIER_VIEW, Permission.PO_APPROVE));

        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/purchase-orders")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(creatorAndApprover)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "supplierId": "%s",
                                                  "destinationLocationId": "%s",
                                                  "lines": [{"variantId": "%s", "quantity": 6, "unitCost": 120.00}]
                                                }
                                                """
                                                        .formatted(
                                                                supplierId,
                                                                wh.getId(),
                                                                variant.getId())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID po1Id =
                UUID.fromString(
                        objectMapper
                                .readTree(created.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Non-owner creator cannot self-approve while require_po_approval = true
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + po1Id + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(creatorAndApprover))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SELF_APPROVAL_NOT_ALLOWED"));

        // Different user with PO_APPROVE can approve
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + po1Id + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(secondApprover))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // Disable procurement.require_po_approval -> PO_CREATE holder can self-approve
        mockMvc.perform(
                        put("/api/v1/settings")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"values":{"%s":"false"}}
                                        """
                                                .formatted(
                                                        SettingKey.PROCUREMENT_REQUIRE_PO_APPROVAL
                                                                .getKey())))
                .andExpect(status().isOk());

        try {
            MvcResult po2Res =
                    mockMvc.perform(
                                    post("/api/v1/purchase-orders")
                                            .with(CsrfTestSupport.csrf())
                                            .cookie(creatorAndApprover)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                                                    {
                                                      "supplierId": "%s",
                                                      "destinationLocationId": "%s",
                                                      "lines": [{"variantId": "%s", "quantity": 3, "unitCost": 120.00}]
                                                    }
                                                    """
                                                            .formatted(
                                                                    supplierId,
                                                                    wh.getId(),
                                                                    variant.getId())))
                            .andExpect(status().isCreated())
                            .andReturn();
            UUID po2Id =
                    UUID.fromString(
                            objectMapper
                                    .readTree(po2Res.getResponse().getContentAsString())
                                    .get("id")
                                    .asText());

            mockMvc.perform(
                            post("/api/v1/purchase-orders/" + po2Id + "/approve")
                                    .with(CsrfTestSupport.csrf())
                                    .cookie(creatorAndApprover))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("APPROVED"));
        } finally {
            mockMvc.perform(
                            put("/api/v1/settings")
                                    .with(CsrfTestSupport.csrf())
                                    .cookie(owner)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"values":{"%s":"true"}}
                                            """
                                                    .formatted(
                                                            SettingKey
                                                                    .PROCUREMENT_REQUIRE_PO_APPROVAL
                                                                    .getKey())))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName(
            "receive-only user sees only receivable POs at their location with zero money keys")
    void receiveOnlyVisibilityAndLocationScope() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        ProductVariant variant = createProductAndVariant("RCVONLY-" + suffix);
        UUID supplierId = createSupplier(owner, "RcvOnly Sup " + suffix, "01733334444", null);

        // WH approved PO (receivable at WH)
        UUID whApprovedId = createPo(owner, supplierId, wh.getId(), variant.getId(), 10, "300.00");
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + whApprovedId + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());

        // WH draft PO (NOT receivable -> hidden from PO_RECEIVE-only user)
        UUID whDraftId = createPo(owner, supplierId, wh.getId(), variant.getId(), 4, "300.00");

        // DM approved PO (other location -> 404 for WH PO_RECEIVE user)
        UUID dmApprovedId = createPo(owner, supplierId, dm.getId(), variant.getId(), 8, "300.00");
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + dmApprovedId + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());

        Cookie whReceiveOnly =
                createAndSignInStaff(
                        "rcvonly_" + suffix, wh.getId(), List.of(Permission.PO_RECEIVE));

        // List returns WH receivable POs only, zero money keys
        MvcResult listRes =
                mockMvc.perform(get("/api/v1/purchase-orders").cookie(whReceiveOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode listJson = objectMapper.readTree(listRes.getResponse().getContentAsString());
        boolean foundWhApproved = false;
        for (JsonNode row : listJson) {
            String id = row.get("id").asText();
            assertFalse(id.equals(whDraftId.toString()));
            assertFalse(id.equals(dmApprovedId.toString()));
            assertEquals(wh.getId().toString(), row.get("destinationLocationId").asText());
            assertFalse(row.has("totalAmount"));
            if (id.equals(whApprovedId.toString())) {
                foundWhApproved = true;
            }
        }
        assertTrue(foundWhApproved);

        // Open WH approved PO -> 200 with zero money keys
        MvcResult detailRes =
                mockMvc.perform(
                                get("/api/v1/purchase-orders/" + whApprovedId)
                                        .cookie(whReceiveOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode detailJson = objectMapper.readTree(detailRes.getResponse().getContentAsString());
        assertFalse(detailJson.has("totalAmount"));
        assertFalse(detailJson.get("lines").get(0).has("unitCost"));
        assertFalse(detailJson.get("lines").get(0).has("lineTotal"));

        // WH draft PO -> 404; DM approved PO -> 404
        assertOutOfScope(
                mockMvc.perform(get("/api/v1/purchase-orders/" + whDraftId).cookie(whReceiveOnly)));
        assertOutOfScope(
                mockMvc.perform(
                        get("/api/v1/purchase-orders/" + dmApprovedId).cookie(whReceiveOnly)));
        assertOutOfScope(
                mockMvc.perform(
                        get("/api/v1/purchase-orders?destinationLocationId=" + dm.getId())
                                .cookie(whReceiveOnly)));
    }

    private UUID createSupplier(Cookie owner, String name, String phone, String whatsappNumber)
            throws Exception {
        String body =
                objectMapper.writeValueAsString(
                        new java.util.LinkedHashMap<>() {
                            {
                                put("name", name);
                                put("phone", phone);
                                put("whatsappNumber", whatsappNumber);
                                put("contactName", "Contact " + name);
                            }
                        });
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private UUID createPo(
            Cookie actor,
            UUID supplierId,
            UUID destinationId,
            UUID variantId,
            int qty,
            String unitCost)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(actor)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "supplierId": "%s",
                                                  "destinationLocationId": "%s",
                                                  "lines": [{"variantId": "%s", "quantity": %d, "unitCost": %s}]
                                                }
                                                """
                                                        .formatted(
                                                                supplierId,
                                                                destinationId,
                                                                variantId,
                                                                qty,
                                                                unitCost)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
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
                                code + "-M",
                                "Black",
                                "M",
                                null,
                                new BigDecimal("650.00"),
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
