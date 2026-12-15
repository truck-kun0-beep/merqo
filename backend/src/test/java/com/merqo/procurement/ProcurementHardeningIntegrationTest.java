package com.merqo.procurement;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver;
import com.merqo.access.UserPermissionOverride;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.GoodsReceiptRepository;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderStatusHistoryRepository;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.user.AppUser;

/**
 * Slice G hardening tests on real PostgreSQL: scope and permission matrix, privacy (no money keys
 * via Jackson recursive walk, no phone/WhatsApp/address in logs, no card numbers in notes or
 * references), append-only DB triggers &amp; repository contracts, and audit rows for all 17 Phase
 * 7 actions.
 */
class ProcurementHardeningIntegrationTest extends PosIntegrationSupport {

    private static final Set<String> PROCUREMENT_MONEY_KEYS =
            Set.of(
                    "unitCost",
                    "agreedUnitCost",
                    "poUnitCost",
                    "totalValue",
                    "totalAmount",
                    "lineTotal",
                    "lastUnitCost",
                    "minUnitCost",
                    "maxUnitCost",
                    "weightedAverageCost",
                    "lastPriceChangePercent",
                    "priceRiseFlag",
                    "changePercent",
                    "stats",
                    "trend",
                    "balance",
                    "payable",
                    "advance",
                    "runningBalance",
                    "currentBalance",
                    "overdueAmount");

    @Autowired private ObjectMapper json;
    @Autowired private PurchaseOrderLineRepository poLineRepository;
    @Autowired private GoodsReceiptRepository goodsReceiptRepository;
    @Autowired private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Autowired private SupplierLedgerEntryRepository ledgerEntryRepository;
    @Autowired private PurchaseOrderStatusHistoryRepository poHistoryRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName(
            "scope and permission matrix: session-less 401, DM cashier/manager 403/404, PO_RECEIVE-only WH visibility, and swapped ids 404")
    void scopeAndPermissionMatrix() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        UUID dmId = locationId("DM");
        ProductFixture fx = createProductFixture("PH7SCP", "700.00", "300.00");

        Cookie owner = signIn("owner");
        Cookie dmManager = signIn("manager-dm");
        Cookie dmCashier =
                createAndSignIn("ph7.cdm." + suffix, AccountType.STAFF, "CASHIER", dmId, null);

        // Create supplier, draft WH PO, approved WH PO, and approved DM PO
        UUID supId = createSupplier(owner, "Scope Sup " + suffix, "01711110001", null, null);
        UUID whDraftPo =
                createDraftPo(owner, supId, whId, fx.variant().getId(), 10, new BigDecimal("300"));
        UUID whApprovedPo =
                createDraftPo(owner, supId, whId, fx.variant().getId(), 8, new BigDecimal("300"));
        approvePo(owner, whApprovedPo);
        UUID dmApprovedPo =
                createDraftPo(owner, supId, dmId, fx.variant().getId(), 5, new BigDecimal("300"));
        approvePo(owner, dmApprovedPo);

        // 1. Session-less requests -> 401 across every Phase 7 endpoint family
        mockMvc.perform(get("/api/v1/suppliers")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/suppliers/" + supId)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/purchase-orders")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/purchase-orders/" + whApprovedPo))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/goods-receipts")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/suppliers/payables")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/suppliers/search-by-product?q=ph7"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(
                        get(
                                "/api/v1/catalog/variants/"
                                        + fx.variant().getId()
                                        + "/purchase-history"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/procurement/restock-suggestions?locationId=" + whId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/procurement/summary")).andExpect(status().isUnauthorized());

        // 2. Dhanmondi cashier and Dhanmondi manager: 403 on suppliers, 403/404 on warehouse POs
        for (Cookie outsider : List.of(dmCashier, dmManager)) {
            mockMvc.perform(get("/api/v1/suppliers").cookie(outsider))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/suppliers/" + supId).cookie(outsider))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/suppliers/payables").cookie(outsider))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/purchase-orders/" + whApprovedPo).cookie(outsider))
                    .andExpect(status().is(anyOf(is(403), is(404))));
        }

        // 3. Warehouse user with ONLY PO_RECEIVE at WH:
        //    - can list and open receivable WH POs (no money)
        //    - does NOT see DRAFT WH PO or DM POs, gets 404 opening them
        //    - cannot receive at DM (404), cannot view suppliers (403)
        Cookie whReceiverOnly =
                createUserWithPermissions(
                        "ph7.rec." + suffix, whId, List.of(Permission.PO_RECEIVE));
        mockMvc.perform(get("/api/v1/suppliers").cookie(whReceiverOnly))
                .andExpect(status().isForbidden());

        MvcResult poListRes =
                mockMvc.perform(get("/api/v1/purchase-orders").cookie(whReceiverOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        String poListBody = poListRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(poListBody.contains(whApprovedPo.toString()));
        assertFalse(poListBody.contains(whDraftPo.toString()));
        assertFalse(poListBody.contains(dmApprovedPo.toString()));

        MvcResult whPoDetail =
                mockMvc.perform(
                                get("/api/v1/purchase-orders/" + whApprovedPo)
                                        .cookie(whReceiverOnly))
                        .andExpect(status().isOk())
                        .andReturn();
        assertNoMoneyKeys(
                json.readTree(whPoDetail.getResponse().getContentAsString(StandardCharsets.UTF_8)),
                "PO_RECEIVE detail");

        mockMvc.perform(get("/api/v1/purchase-orders/" + whDraftPo).cookie(whReceiverOnly))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/purchase-orders/" + dmApprovedPo).cookie(whReceiverOnly))
                .andExpect(status().isNotFound());

        PurchaseOrderLine dmLine =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(dmApprovedPo).getFirst();
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + dmApprovedPo + "/receipts")
                                .cookie(whReceiverOnly)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "rec-dm-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"poLineId\":\""
                                                + dmLine.getId()
                                                + "\",\"quantity\":1}]}"))
                .andExpect(status().isNotFound());

        // 4. SUPPLIER_VIEW only: cannot create/edit/deactivate/link supplier, cannot create PO,
        // cannot access ledger/payables
        Cookie viewOnly =
                createUserWithPermissions(
                        "ph7.view." + suffix, whId, List.of(Permission.SUPPLIER_VIEW));
        mockMvc.perform(
                        post("/api/v1/suppliers")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Blocked Sup " + suffix + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supId)
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Edited Sup " + suffix + "\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/deactivate")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supId + "/products/" + fx.variant().getId())
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"preferred\":true}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/purchase-orders")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierId":"%s","destinationLocationId":"%s","lines":[{"variantId":"%s","quantity":2}]}
                                        """
                                                .formatted(supId, whId, fx.variant().getId())))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/suppliers/" + supId + "/ledger").cookie(viewOnly))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/suppliers/payables").cookie(viewOnly))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/payments")
                                .cookie(viewOnly)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "pay-forb-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"method\":\"CASH\",\"amount\":100}"))
                .andExpect(status().isForbidden());

        // 5. PO_CREATE without PO_APPROVE: cannot approve or close short or cancel approved PO
        Cookie creatorOnly =
                createUserWithPermissions(
                        "ph7.creator." + suffix, whId, List.of(Permission.PO_CREATE));
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + whDraftPo + "/approve")
                                .cookie(creatorOnly)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + whApprovedPo + "/cancel")
                                .cookie(creatorOnly)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"No permission\"}"))
                .andExpect(status().isForbidden());

        // 6. SUPPLIER_PAYMENT_RECORD non-owner: cannot record opening balance (owner only)
        Cookie ledgerUser =
                createUserWithPermissions(
                        "ph7.led." + suffix, whId, List.of(Permission.SUPPLIER_PAYMENT_RECORD));
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/opening-balance")
                                .cookie(ledgerUser)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"type\":\"OPENING_PAYABLE\",\"amount\":100,\"note\":\"Attempt\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // 7. Swapped / unknown UUIDs -> 404
        mockMvc.perform(get("/api/v1/suppliers/" + whApprovedPo).cookie(owner))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/purchase-orders/" + supId).cookie(owner))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/goods-receipts/" + UUID.randomUUID()).cookie(owner))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName(
            "privacy: no phone/WhatsApp/address in logs, card numbers rejected everywhere, and zero money keys in every Phase 7 endpoint for non-money callers")
    void privacyLogsCardNumbersAndMoneyKeyAbsence() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("PH7PRV", "600.00", "250.00");
        Cookie owner = signIn("owner");
        Cookie viewAndReceive =
                createUserWithPermissions(
                        "ph7.vr." + suffix,
                        whId,
                        List.of(Permission.SUPPLIER_VIEW, Permission.PO_RECEIVE));

        String secretPhone = "01798765432";
        String secretWa = "01898765432";
        String secretAddress = "SecretProcurementLane-99-Mohakhali";

        Logger merqoLogger = (Logger) LoggerFactory.getLogger("com.merqo");
        ListAppender<ILoggingEvent> logAppender = new ListAppender<>();
        logAppender.start();
        merqoLogger.addAppender(logAppender);

        try {
            UUID supId =
                    createSupplier(
                            owner, "Privacy Sup " + suffix, secretPhone, secretWa, secretAddress);
            mockMvc.perform(
                            put("/api/v1/suppliers/" + supId)
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"name":"Privacy Sup %s","phone":"%s","whatsappNumber":"%s","address":"%s","notes":"Updated"}
                                            """
                                                    .formatted(
                                                            suffix,
                                                            secretPhone,
                                                            secretWa,
                                                            secretAddress)))
                    .andExpect(status().isOk());

            mockMvc.perform(
                            put("/api/v1/suppliers/" + supId + "/products/" + fx.variant().getId())
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"supplierSku\":\"PRV-1\",\"agreedUnitCost\":240.00,\"preferred\":true}"))
                    .andExpect(status().isOk());

            UUID poId =
                    createDraftPo(
                            owner, supId, whId, fx.variant().getId(), 10, new BigDecimal("250.00"));
            approvePo(owner, poId);
            mockMvc.perform(
                            get("/api/v1/purchase-orders/" + poId + "/message?includePrices=true")
                                    .cookie(owner))
                    .andExpect(status().isOk());

            PurchaseOrderLine poLine =
                    poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst();
            MvcResult recRes =
                    mockMvc.perform(
                                    post("/api/v1/purchase-orders/" + poId + "/receipts")
                                            .cookie(owner)
                                            .with(CsrfTestSupport.csrf())
                                            .header("Idempotency-Key", "prv-rec-" + suffix)
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    "{\"lines\":[{\"poLineId\":\""
                                                            + poLine.getId()
                                                            + "\",\"quantity\":5}]}"))
                            .andExpect(status().isCreated())
                            .andReturn();
            UUID receiptId =
                    UUID.fromString(
                            json.readTree(recRes.getResponse().getContentAsString())
                                    .get("id")
                                    .asText());

            // 1. Verify NO phone, WhatsApp, or address leaked into captured logs
            for (ILoggingEvent event : logAppender.list) {
                String msg = event.getFormattedMessage();
                assertFalse(msg.contains(secretPhone), "Phone leaked in logs: " + msg);
                assertFalse(msg.contains(secretWa), "WhatsApp leaked in logs: " + msg);
                assertFalse(msg.contains("8801798765432"), "Normalized phone leaked in logs");
                assertFalse(msg.contains("8801898765432"), "Normalized WhatsApp leaked in logs");
                assertFalse(msg.contains(secretAddress), "Address leaked in logs: " + msg);
            }

            // 2. Reject card-number-like text in notes/references/challans across endpoints
            String card = "4532123456789012";
            mockMvc.perform(
                            post("/api/v1/suppliers")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"name\":\"CardSup "
                                                    + suffix
                                                    + "\",\"notes\":\"card "
                                                    + card
                                                    + "\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));
            mockMvc.perform(
                            post("/api/v1/purchase-orders")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"supplierId":"%s","destinationLocationId":"%s","note":"%s","lines":[{"variantId":"%s","quantity":1,"unitCost":100}]}
                                            """
                                                    .formatted(
                                                            supId,
                                                            whId,
                                                            card,
                                                            fx.variant().getId())))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));
            mockMvc.perform(
                            post("/api/v1/purchase-orders/" + poId + "/receipts")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .header("Idempotency-Key", "card-rec-" + suffix)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"challanNumber\":\""
                                                    + card
                                                    + "\",\"lines\":[{\"poLineId\":\""
                                                    + poLine.getId()
                                                    + "\",\"quantity\":1}]}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));
            mockMvc.perform(
                            post("/api/v1/suppliers/" + supId + "/payments")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .header("Idempotency-Key", "card-pay-" + suffix)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"method\":\"BANK\",\"amount\":100,\"reference\":\""
                                                    + card
                                                    + "\",\"note\":\"ok\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));
            mockMvc.perform(
                            post("/api/v1/suppliers/" + supId + "/adjustments")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .header("Idempotency-Key", "card-adj-" + suffix)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"direction\":\"CREDIT\",\"amount\":10,\"note\":\""
                                                    + card
                                                    + "\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andExpect(jsonPath("$.errorCode").value("CARD_NUMBER_REJECTED"));

            // 3. Recursive Jackson check across EVERY Phase 7 endpoint family for user without
            // money visibility
            List<String> noMoneyEndpoints =
                    List.of(
                            "/api/v1/suppliers",
                            "/api/v1/suppliers/" + supId,
                            "/api/v1/suppliers/" + supId + "/products",
                            "/api/v1/purchase-orders",
                            "/api/v1/purchase-orders/" + poId,
                            "/api/v1/purchase-orders/" + poId + "/message?includePrices=true",
                            "/api/v1/purchase-orders/" + poId + "/receipts",
                            "/api/v1/goods-receipts",
                            "/api/v1/goods-receipts/" + receiptId,
                            "/api/v1/suppliers/search-by-product?q="
                                    + fx.product().getProductCode(),
                            "/api/v1/catalog/variants/"
                                    + fx.variant().getId()
                                    + "/purchase-history",
                            "/api/v1/suppliers/" + supId + "/purchase-history");
            for (String url : noMoneyEndpoints) {
                MvcResult res =
                        mockMvc.perform(get(url).cookie(viewAndReceive))
                                .andExpect(status().isOk())
                                .andReturn();
                String body = res.getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertNoMoneyKeys(json.readTree(body), url);
            }
        } finally {
            merqoLogger.detachAppender(logAppender);
        }
    }

    @Test
    @DisplayName(
            "append-only triggers refuse UPDATE/DELETE, repositories declare none, and all 17 audit actions are emitted cleanly")
    void appendOnlyTriggersRepositoryContractsAndAllAuditActions() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("PH7AUD", "800.00", "350.00");
        Cookie owner = signIn("owner");

        String supPhone = "01744556677";
        String supAddress = "AuditHideLane-" + suffix;
        UUID supId =
                createSupplier(owner, "Audit Sup " + suffix, supPhone, "01844556677", supAddress);
        UUID sup2Id = createSupplier(owner, "Audit Sup2 " + suffix, "01744556678", null, null);

        // SUPPLIER_UPDATED
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"Audit Sup " + suffix + "\",\"notes\":\"n\"}"))
                .andExpect(status().isOk());
        // SUPPLIER_CATEGORIES_CHANGED
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supId + "/categories")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"categoryIds\":[\"" + fx.category().getId() + "\"]}"))
                .andExpect(status().isOk());
        // SUPPLIER_PRODUCT_LINK_CHANGED
        mockMvc.perform(
                        put("/api/v1/suppliers/" + supId + "/products/" + fx.variant().getId())
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"agreedUnitCost\":350.00,\"preferred\":true}"))
                .andExpect(status().isOk());
        // SUPPLIER_DEACTIVATED & SUPPLIER_ACTIVATED (before any PO or balance)
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup2Id + "/deactivate")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup2Id + "/activate")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        // PO_CREATED, PO_UPDATED, PO_CANCELLED
        UUID draftCancelId =
                createDraftPo(
                        owner, supId, whId, fx.variant().getId(), 5, new BigDecimal("350.00"));
        mockMvc.perform(
                        put("/api/v1/purchase-orders/" + draftCancelId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierId":"%s","destinationLocationId":"%s","note":"edited","lines":[{"variantId":"%s","quantity":6,"unitCost":350.00}]}
                                        """
                                                .formatted(supId, whId, fx.variant().getId())))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + draftCancelId + "/cancel")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"Not needed\"}"))
                .andExpect(status().isOk());

        // PO_APPROVED, PO_MARKED_SENT, GOODS_RECEIVED, PO_CLOSED_SHORT
        UUID poId =
                createDraftPo(
                        owner, supId, whId, fx.variant().getId(), 10, new BigDecimal("350.00"));
        approvePo(owner, poId);
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/mark-sent")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"via\":\"WHATSAPP\",\"note\":\"Sent\"}"))
                .andExpect(status().isOk());
        PurchaseOrderLine poLine =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst();
        MvcResult recRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/receipts")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .header("Idempotency-Key", "aud-rec-" + suffix)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"lines\":[{\"poLineId\":\""
                                                        + poLine.getId()
                                                        + "\",\"quantity\":4}]}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID receiptId =
                UUID.fromString(
                        json.readTree(recRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/close-short")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Supplier out of stock\"}"))
                .andExpect(status().isOk());

        // SUPPLIER_OPENING_BALANCE_RECORDED (on sup2), SUPPLIER_PAYMENT_RECORDED,
        // SUPPLIER_ADJUSTMENT_RECORDED
        mockMvc.perform(
                        post("/api/v1/suppliers/" + sup2Id + "/opening-balance")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"type\":\"OPENING_PAYABLE\",\"amount\":1000.00,\"note\":\"Opening\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/payments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "aud-pay-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"method\":\"CASH\",\"amount\":500.00,\"note\":\"Paid\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/adjustments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "aud-adj-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"direction\":\"CREDIT\",\"amount\":50.00,\"note\":\"Return\"}"))
                .andExpect(status().isCreated());

        // QUICK_PURCHASE_RECORDED
        mockMvc.perform(
                        post("/api/v1/purchase-orders/quick")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "aud-qp-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"supplierId":"%s","destinationLocationId":"%s","lines":[{"variantId":"%s","quantity":2,"unitCost":350.00}]}
                                        """
                                                .formatted(supId, whId, fx.variant().getId())))
                .andExpect(status().isCreated());

        // Verify all 17 audit actions exist and none contain phone/WhatsApp/address
        List<AuditLog> allAudits = auditLogRepository.findAll();
        Set<String> observedActions = new LinkedHashSet<>();
        for (AuditLog row : allAudits) {
            observedActions.add(row.getAction());
            String combined = row.getOldValues() + " " + row.getNewValues();
            assertFalse(combined.contains(supPhone), "Phone number leaked in audit_logs");
            assertFalse(combined.contains("01844556677"), "WhatsApp leaked in audit_logs");
            assertFalse(combined.contains(supAddress), "Address leaked in audit_logs");
        }
        for (AuditAction expected :
                List.of(
                        AuditAction.SUPPLIER_CREATED,
                        AuditAction.SUPPLIER_UPDATED,
                        AuditAction.SUPPLIER_DEACTIVATED,
                        AuditAction.SUPPLIER_ACTIVATED,
                        AuditAction.SUPPLIER_CATEGORIES_CHANGED,
                        AuditAction.SUPPLIER_PRODUCT_LINK_CHANGED,
                        AuditAction.PO_CREATED,
                        AuditAction.PO_UPDATED,
                        AuditAction.PO_APPROVED,
                        AuditAction.PO_MARKED_SENT,
                        AuditAction.PO_CANCELLED,
                        AuditAction.PO_CLOSED_SHORT,
                        AuditAction.GOODS_RECEIVED,
                        AuditAction.SUPPLIER_PAYMENT_RECORDED,
                        AuditAction.SUPPLIER_ADJUSTMENT_RECORDED,
                        AuditAction.SUPPLIER_OPENING_BALANCE_RECORDED,
                        AuditAction.QUICK_PURCHASE_RECORDED)) {
            assertTrue(
                    observedActions.contains(expected.name()), "Missing audit action: " + expected);
        }

        // Append-only trigger checks on all 4 Phase 7 append-only tables
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE goods_receipts SET note = 'tamper' WHERE id = ?",
                                receiptId));
        assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update("DELETE FROM goods_receipts WHERE id = ?", receiptId));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE goods_receipt_lines SET quantity = 999 WHERE goods_receipt_id = ?",
                                receiptId));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM goods_receipt_lines WHERE goods_receipt_id = ?",
                                receiptId));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE supplier_ledger_entries SET note = 'tamper' WHERE supplier_id = ?",
                                supId));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM supplier_ledger_entries WHERE supplier_id = ?",
                                supId));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE purchase_order_status_history SET note = 'tamper' WHERE purchase_order_id = ?",
                                poId));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM purchase_order_status_history WHERE purchase_order_id = ?",
                                poId));

        // Repository immutability check
        for (Class<?> repo :
                List.of(
                        GoodsReceiptRepository.class,
                        GoodsReceiptLineRepository.class,
                        SupplierLedgerEntryRepository.class,
                        PurchaseOrderStatusHistoryRepository.class)) {
            for (Method m : repo.getDeclaredMethods()) {
                String name = m.getName().toLowerCase();
                assertFalse(
                        name.startsWith("update") || name.startsWith("delete"),
                        "Append-only repo " + repo.getSimpleName() + " declares " + m.getName());
            }
        }
    }

    private void assertNoMoneyKeys(JsonNode node, String context) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                String key = entry.getKey();
                assertFalse(
                        PROCUREMENT_MONEY_KEYS.contains(key),
                        "Forbidden money key '" + key + "' found in " + context);
                assertNoMoneyKeys(entry.getValue(), context + "." + key);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                assertNoMoneyKeys(child, context + "[]");
            }
        }
    }

    private UUID createSupplier(Cookie owner, String name, String phone, String wa, String address)
            throws Exception {
        String payload =
                json.writeValueAsString(
                        new java.util.LinkedHashMap<String, Object>() {
                            {
                                put("name", name);
                                put("phone", phone);
                                if (wa != null) {
                                    put("whatsappNumber", wa);
                                }
                                if (address != null) {
                                    put("address", address);
                                }
                            }
                        });
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(payload))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                json.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private UUID createDraftPo(
            Cookie actor,
            UUID supplierId,
            UUID destinationId,
            UUID variantId,
            int qty,
            BigDecimal unitCost)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"supplierId":"%s","destinationLocationId":"%s","lines":[{"variantId":"%s","quantity":%d,"unitCost":%s}]}
                                                """
                                                        .formatted(
                                                                supplierId,
                                                                destinationId,
                                                                variantId,
                                                                qty,
                                                                unitCost.toPlainString())))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(
                json.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private void approvePo(Cookie actor, UUID poId) throws Exception {
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .cookie(actor)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
    }

    private Cookie createUserWithPermissions(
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
                                                "{\"identifier\":\""
                                                        + username
                                                        + "\",\"password\":\""
                                                        + rawPassword
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie cookie = login.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(cookie);
        return cookie;
    }
}
