package com.merqo.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

class SupplierLedgerIntegrationTest extends ScopeTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private SupplierLedgerService ledgerService;
    @Autowired private ReceivingService receivingService;
    @Autowired private LocationRepository locationRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName(
            "payments, advance note rule, duplicate reference, adjustments, running balance, and opening balance rules")
    void paymentsAdjustmentsOpeningBalanceAndRunningBalance() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();

        UUID sup1 = createSupplier(owner, "Ledger Sup1 " + suffix, 15);
        UUID sup2 = createSupplier(owner, "Ledger Sup2 " + suffix, 10);

        Cookie financeUser =
                createAndSignInStaff(
                        "fin_" + suffix,
                        wh.getId(),
                        List.of(Permission.SUPPLIER_VIEW, Permission.SUPPLIER_PAYMENT_RECORD));
        Cookie viewerOnly =
                createAndSignInStaff(
                        "view_" + suffix, wh.getId(), List.of(Permission.SUPPLIER_VIEW));

        // 1. Opening balance is owner-only
        assertForbidden(
                mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/opening-balance")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"type":"OPENING_PAYABLE","amount":1000.00,"note":"Prior dues"}
                                        """)));

        // Opening balance requires note
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/opening-balance")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"type":"OPENING_PAYABLE","amount":1000.00,"note":""}
                                        """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("REASON_REQUIRED"));

        // Owner records opening payable 1000.00 on sup1
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/opening-balance")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"type":"OPENING_PAYABLE","amount":1000.00,"note":"Pre-Merqo balance"}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryType").value("OPENING_PAYABLE"))
                .andExpect(jsonPath("$.currentBalance").value(1000.00));

        // Second opening balance on same supplier -> 409 OPENING_BALANCE_NOT_ALLOWED
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/opening-balance")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"type":"OPENING_ADVANCE","amount":500.00,"note":"Duplicate"}
                                        """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPENING_BALANCE_NOT_ALLOWED"));

        // 2. Payment of 400.00 via BKASH requires reference -> succeeds with uppercase ref
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "pay-noref-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"method":"BKASH","amount":400.00}
                                        """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_REFERENCE_REQUIRED"));

        String pay1Key = "pay-1-" + suffix;
        String pay1Body =
                """
                {"method":"BKASH","amount":400.00,"reference":"bkash-tx-%s","note":"First installment"}
                """
                        .formatted(suffix);
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", pay1Key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(pay1Body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.reference").value(("BKASH-TX-" + suffix).toUpperCase()))
                .andExpect(jsonPath("$.currentBalance").value(600.00));

        // Idempotent replay returns 200 OK; different payload with same key returns 409
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", pay1Key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(pay1Body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentBalance").value(600.00));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", pay1Key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"method":"BKASH","amount":450.00,"reference":"bkash-tx-%s"}
                                        """
                                                .formatted(suffix)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Duplicate payment reference for same supplier + method -> 409 DUPLICATE_REFERENCE
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "pay-dupref-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"method":"BKASH","amount":100.00,"reference":"BKASH-TX-%s"}
                                        """
                                                .formatted(suffix)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_REFERENCE"));

        // Payment above payable (600.00) without note -> 422 PAYMENT_NOTE_REQUIRED; with note ->
        // creates advance
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "pay-adv-nonote-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"method":"CASH","amount":900.00}
                                        """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PAYMENT_NOTE_REQUIRED"));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/payments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "pay-adv-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"method":"CASH","amount":900.00,"note":"Advance for Eid stock"}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentBalance").value(-300.00))
                .andExpect(jsonPath("$.payable").value(0.00))
                .andExpect(jsonPath("$.advance").value(300.00));

        // 3. Adjustments: DEBIT 500.00 and CREDIT 100.00 -> net balance becomes -300 + 500 - 100 =
        // 100.00
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/adjustments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "adj-1-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"direction":"DEBIT","amount":500.00,"note":"Packaging charge"}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentBalance").value(200.00));

        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup1 + "/adjustments")
                                .with(CsrfTestSupport.csrf())
                                .cookie(financeUser)
                                .header("Idempotency-Key", "adj-2-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"direction":"CREDIT","amount":100.00,"note":"Damaged goods credit"}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentBalance").value(100.00));

        // Ledger entries newest first with running balance
        MvcResult ledgerRes =
                mockMvc.perform(get("/api/v1/suppliers/" + sup1 + "/ledger").cookie(financeUser))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.currentBalance").value(100.00))
                        .andExpect(jsonPath("$.payable").value(100.00))
                        .andExpect(jsonPath("$.advance").value(0.00))
                        .andExpect(jsonPath("$.entries.length()").value(5))
                        .andReturn();
        JsonNode ledgerJson = objectMapper.readTree(ledgerRes.getResponse().getContentAsString());
        // Newest entry is ADJUSTMENT_CREDIT (running 100.00); oldest is OPENING_PAYABLE (running
        // 1000.00)
        assertEquals(
                "ADJUSTMENT_CREDIT", ledgerJson.get("entries").get(0).get("entryType").asText());
        assertEquals(
                100.00, ledgerJson.get("entries").get(0).get("runningBalance").asDouble(), 0.001);
        assertEquals("OPENING_PAYABLE", ledgerJson.get("entries").get(4).get("entryType").asText());
        assertEquals(
                1000.00, ledgerJson.get("entries").get(4).get("runningBalance").asDouble(), 0.001);

        // Viewer without SUPPLIER_PAYMENT_RECORD gets 403 on ledger and payables
        assertForbidden(
                mockMvc.perform(get("/api/v1/suppliers/" + sup1 + "/ledger").cookie(viewerOnly)));
        assertForbidden(mockMvc.perform(get("/api/v1/suppliers/payables").cookie(viewerOnly)));

        // Opening balance cannot be recorded after a purchase already exists on sup2
        ProductVariant variant = createProductAndVariant("OB-SUP2-" + suffix);
        AppUser ownerUser = userRepository.findByUsernameIgnoreCase("owner").orElseThrow();
        AccessContext ownerCtx =
                new AccessContext(
                        ownerUser.getId(),
                        ownerUser.getUsername(),
                        AccountType.OWNER,
                        EffectivePermissions.forOwner(),
                        java.util.Set.of(),
                        false);
        receivingService.quickPurchase(
                ownerCtx,
                new ReceivingService.QuickPurchaseInput(
                        sup2,
                        wh.getId(),
                        null,
                        null,
                        "Initial purchase",
                        List.of(
                                new ReceivingService.QuickPurchaseLineInput(
                                        variant.getId(), 2, new BigDecimal("200.00")))),
                "qp-sup2-" + suffix);
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup2 + "/opening-balance")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"type":"OPENING_PAYABLE","amount":100.00,"note":"Too late"}
                                        """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("OPENING_BALANCE_NOT_ALLOWED"));
    }

    @Test
    @DisplayName("payables endpoint calculates FIFO aging buckets and supports filters")
    void payablesAgingAndFilters() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        AppUser ownerUser = userRepository.findByUsernameIgnoreCase("owner").orElseThrow();
        AccessContext ownerCtx =
                new AccessContext(
                        ownerUser.getId(),
                        ownerUser.getUsername(),
                        AccountType.OWNER,
                        EffectivePermissions.forOwner(),
                        java.util.Set.of(),
                        false);

        // Supplier A: 0 days terms, opening payable 45 days ago = 1000, debit 5 days ago = 500,
        // payment 2 days ago = 400
        // FIFO: 400 reduces oldest bill (45d ago) to 600 (OVERDUE_31_60), newer debit = 500
        // (OVERDUE_1_30)
        UUID supA = createSupplier(owner, "AgingA " + suffix, 0);
        Instant now = Instant.now();
        ledgerService.recordOpeningBalanceInternal(
                ownerCtx,
                supA,
                new SupplierLedgerService.OpeningBalanceInput(
                        "OPENING_PAYABLE", new BigDecimal("1000.00"), "Old bill"),
                now.minus(45, ChronoUnit.DAYS),
                null);
        ledgerService.recordAdjustmentInternal(
                ownerCtx,
                supA,
                new SupplierLedgerService.AdjustmentInput(
                        "DEBIT", new BigDecimal("500.00"), "Recent charge"),
                "adj-aging-" + suffix,
                now.minus(5, ChronoUnit.DAYS),
                null);
        ledgerService.recordPaymentInternal(
                ownerCtx,
                supA,
                new SupplierLedgerService.PaymentInput(
                        com.merqo.procurement.domain.SupplierPaymentMethod.CASH,
                        new BigDecimal("400.00"),
                        null,
                        "Partial payment",
                        null),
                "pay-aging-" + suffix,
                now.minus(2, ChronoUnit.DAYS),
                null);

        // Supplier B: 30 days terms, opening payable today = 800 (NOT_DUE)
        UUID supB = createSupplier(owner, "AgingB " + suffix, 30);
        ledgerService.recordOpeningBalanceInternal(
                ownerCtx,
                supB,
                new SupplierLedgerService.OpeningBalanceInput(
                        "OPENING_PAYABLE", new BigDecimal("800.00"), "Not due yet"),
                now,
                null);

        // Filter by suffix
        MvcResult allRes =
                mockMvc.perform(get("/api/v1/suppliers/payables?q=" + suffix).cookie(owner))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.suppliers.length()").value(2))
                        .andExpect(jsonPath("$.totals.payable").value(1900.00))
                        .andExpect(jsonPath("$.totals.overdue").value(1100.00))
                        .andExpect(jsonPath("$.totals.notDue").value(800.00))
                        .andExpect(jsonPath("$.totals.overdue1To30").value(500.00))
                        .andExpect(jsonPath("$.totals.overdue31To60").value(600.00))
                        .andReturn();
        JsonNode allJson = objectMapper.readTree(allRes.getResponse().getContentAsString());
        assertEquals(2, allJson.get("totals").get("supplierCount").asInt());
        assertEquals(1, allJson.get("totals").get("overdueSupplierCount").asInt());

        // Overdue-only returns only Supplier A
        mockMvc.perform(
                        get("/api/v1/suppliers/payables?overdueOnly=true&q=" + suffix)
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suppliers.length()").value(1))
                .andExpect(jsonPath("$.suppliers[0].supplierId").value(supA.toString()));
    }

    private UUID createSupplier(Cookie owner, String name, int paymentTermsDays) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"name":"%s","phone":"01712345678","paymentTermsDays":%d}
                                                """
                                                        .formatted(name, paymentTermsDays)))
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
                                new BigDecimal("500.00"),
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
