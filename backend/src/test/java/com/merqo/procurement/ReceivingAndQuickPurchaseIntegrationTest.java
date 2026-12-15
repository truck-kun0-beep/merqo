package com.merqo.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLogRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockMovement;
import com.merqo.inventory.StockMovementRepository;
import com.merqo.inventory.domain.MovementType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.pos.SaleLine;
import com.merqo.pos.SaleLineRepository;
import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.persistence.GoodsReceiptLine;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.SupplierLedgerEntry;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

class ReceivingAndQuickPurchaseIntegrationTest extends ScopeTestSupport {

    @Autowired private ObjectMapper objectMapper;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private VariantCostHistoryRepository costHistoryRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private InventoryService inventoryService;
    @Autowired private StockMovementRepository stockMovementRepository;
    @Autowired private SupplierLedgerEntryRepository ledgerEntryRepository;
    @Autowired private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;
    @Autowired private SaleLineRepository saleLineRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName(
            "partial and final receiving updates stock at destination only, writes cost history only on change, feeds POS sale cost snapshot, and enforces idempotency/variance/tolerance")
    void receivingLifecycleCostHistoryPosSnapshotAndRules() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();

        ProductVariant variant = createProductAndVariant("RCV-" + suffix, "800.00");
        // Seed an initial MANUAL cost of 300.00
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        new BigDecimal("300.00"),
                        Instant.now().minusSeconds(60),
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        null,
                        Instant.now().minusSeconds(60)));

        UUID supplierId = createSupplier(owner, "Rcv Sup " + suffix);

        // Create and approve a PO to DM (branch receiving allowed!) for 10 units at 300.00
        UUID poId =
                createAndApprovePo(owner, supplierId, dm.getId(), variant.getId(), 10, "300.00");
        JsonNode poDetail = getPoDetail(owner, poId);
        UUID poLineId = UUID.fromString(poDetail.get("lines").get(0).get("id").asText());

        // Mark sent first
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/mark-sent")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"via\":\"WHATSAPP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SENT"));

        // 1. Partial receipt of 4 units at SAME cost (300.00) -> NO new cost history row
        String idem1 = "rcv-1-" + suffix;
        String payload1 =
                """
                {
                  "challanNumber": "CH-1-%s",
                  "note": "First truck",
                  "lines": [{"poLineId": "%s", "quantity": 4}]
                }
                """
                        .formatted(suffix, poLineId);

        MvcResult rcv1Res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/receipts")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .header("Idempotency-Key", idem1)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(payload1))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.poStatus").value("PARTIALLY_RECEIVED"))
                        .andExpect(jsonPath("$.totalQuantity").value(4))
                        .andExpect(jsonPath("$.totalValue").value(1200.00))
                        .andReturn();
        JsonNode rcv1Json = objectMapper.readTree(rcv1Res.getResponse().getContentAsString());
        UUID receipt1Id = UUID.fromString(rcv1Json.get("id").asText());

        // Double-submit same Idempotency-Key + same payload -> 200 OK returning original receipt
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", idem1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(receipt1Id.toString()));

        // Same Idempotency-Key with changed body -> 409 IDEMPOTENCY_CONFLICT
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", idem1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "challanNumber": "CH-1-%s",
                                          "lines": [{"poLineId": "%s", "quantity": 5}]
                                        }
                                        """
                                                .formatted(suffix, poLineId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("IDEMPOTENCY_CONFLICT"));

        // Duplicate challan number for same supplier -> 409 DUPLICATE_SUPPLIER_INVOICE
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "rcv-dup-ch-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "challanNumber": "CH-1-%s",
                                          "lines": [{"poLineId": "%s", "quantity": 1}]
                                        }
                                        """
                                                .formatted(suffix, poLineId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_SUPPLIER_INVOICE"));

        // Stock rose at DM only, not WH
        StockBalance dmBalance = inventoryService.balanceOf(dm.getId(), variant.getId());
        assertNotNull(dmBalance);
        assertEquals(4, dmBalance.getOnHand());
        assertEquals(null, inventoryService.balanceOf(wh.getId(), variant.getId()));

        // Only 1 cost history row (initial MANUAL 300.00; receiving at 300.00 did NOT add a row)
        assertEquals(
                1,
                costHistoryRepository
                        .findByVariantIdOrderByEffectiveFromDesc(variant.getId())
                        .size());

        // 2. Over-receipt rules: ordered=10, received=4, outstanding=6, tolerance=10% => max=7
        // Trying 8 -> RECEIPT_EXCEEDS_ORDERED
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "rcv-over-max-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines": [{"poLineId": "%s", "quantity": 8}]
                                        }
                                        """
                                                .formatted(poLineId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("RECEIPT_EXCEEDS_ORDERED"));

        // Trying 7 (within tolerance, above outstanding=6) without note -> REASON_REQUIRED
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "rcv-over-nonote-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines": [{"poLineId": "%s", "quantity": 7}]
                                        }
                                        """
                                                .formatted(poLineId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("REASON_REQUIRED"));

        // Price variance > 5% (300 -> 350 = 16.67%) without note -> PRICE_VARIANCE_NOTE_REQUIRED
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "rcv-var-nonote-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines": [{"poLineId": "%s", "quantity": 6, "unitCost": 350.00}]
                                        }
                                        """
                                                .formatted(poLineId)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PRICE_VARIANCE_NOTE_REQUIRED"));

        // Valid final over-receipt (7 units) at 350.00 WITH note -> RECEIVED, new cost 350.00
        MvcResult rcv2Res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/receipts")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(owner)
                                        .header("Idempotency-Key", "rcv-2-" + suffix)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "challanNumber": "CH-2-%s",
                                                  "note": "Supplier sent 1 extra piece and revised yarn rate",
                                                  "lines": [{"poLineId": "%s", "quantity": 7, "unitCost": 350.00}]
                                                }
                                                """
                                                        .formatted(suffix, poLineId)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.poStatus").value("RECEIVED"))
                        .andExpect(jsonPath("$.totalValue").value(2450.00))
                        .andReturn();
        UUID receipt2Id =
                UUID.fromString(
                        objectMapper
                                .readTree(rcv2Res.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Both notes stored on GoodsReceiptLine
        List<GoodsReceiptLine> rcv2Lines =
                goodsReceiptLineRepository.findByGoodsReceiptId(receipt2Id);
        assertEquals(1, rcv2Lines.size());
        assertNotNull(rcv2Lines.get(0).getOverReceiptNote());
        assertNotNull(rcv2Lines.get(0).getPriceChangedNote());

        // Stock at DM is now 4 + 7 = 11; 2 PURCHASE_RECEIPT movements with GOODS_RECEIPT reference
        assertEquals(11, inventoryService.balanceOf(dm.getId(), variant.getId()).getOnHand());
        List<StockMovement> movements =
                stockMovementRepository.findByLocationIdAndVariantIdOrderByCreatedAtDesc(
                        dm.getId(), variant.getId());
        assertEquals(2, movements.size());
        assertTrue(
                movements.stream()
                        .allMatch(
                                m ->
                                        m.getMovementType() == MovementType.PURCHASE_RECEIPT
                                                && "GOODS_RECEIPT".equals(m.getReferenceType())));

        // Cost history now has 2 rows, latest is PURCHASE 350.00 from receipt2Id
        List<VariantCostHistory> costRows =
                costHistoryRepository.findByVariantIdOrderByEffectiveFromDesc(variant.getId());
        assertEquals(2, costRows.size());
        assertEquals(new BigDecimal("350.00"), costRows.get(0).getValue());
        assertEquals(VariantCostHistory.SourceType.PURCHASE, costRows.get(0).getSourceType());
        assertEquals(receipt2Id, costRows.get(0).getSourceId());

        // Ledger has 2 PURCHASE entries summing to 1200 + 2450 = 3650
        List<SupplierLedgerEntry> ledger =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        assertEquals(2, ledger.size());
        assertEquals(LedgerEntryType.PURCHASE, ledger.get(0).getEntryType());
        assertEquals(new BigDecimal("1200.00"), ledger.get(0).getAmount());
        assertEquals(new BigDecimal("2450.00"), ledger.get(1).getAmount());

        // Sell the variant at DM via Phase 3 POS and verify unitCostSnapshot == 350.00
        Cookie dmCashier =
                createAndSignInStaff(
                        "dmcash_" + suffix,
                        dm.getId(),
                        List.of(Permission.POS_CASH_SESSION, Permission.POS_SELL));
        mockMvc.perform(
                        post("/api/v1/pos/sessions")
                                .with(CsrfTestSupport.csrf())
                                .cookie(dmCashier)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId": "%s", "openingCash": 500.00}
                                        """
                                                .formatted(dm.getId())))
                .andExpect(status().isCreated());

        MvcResult saleRes =
                mockMvc.perform(
                                post("/api/v1/pos/sales")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(dmCashier)
                                        .header("Idempotency-Key", "sale-after-rcv-" + suffix)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "locationId": "%s",
                                                  "lines": [{"variantId": "%s", "quantity": 1}],
                                                  "payment": {"method": "CASH", "tendered": 1000.00}
                                                }
                                                """
                                                        .formatted(dm.getId(), variant.getId())))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID saleId =
                UUID.fromString(
                        objectMapper
                                .readTree(saleRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        List<SaleLine> saleLines = saleLineRepository.findBySaleIdOrderByLineIndexAsc(saleId);
        assertEquals(1, saleLines.size());
        assertEquals(new BigDecimal("350.00"), saleLines.get(0).getUnitCostSnapshot());

        // Further receipt on RECEIVED PO is rejected with PO_NOT_RECEIVABLE
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "rcv-after-done-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"lines": [{"poLineId": "%s", "quantity": 1}]}
                                        """
                                                .formatted(poLineId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("PO_NOT_RECEIVABLE"));
    }

    @Test
    @DisplayName(
            "warehouse receiver without PO_APPROVE cannot override cost and sees zero money keys; close-short requires PO_APPROVE and note")
    void receiveOnlyCostOverrideDeniedAndCloseShort() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        ProductVariant variant = createProductAndVariant("RCVMNY-" + suffix, "700.00");
        UUID supplierId = createSupplier(owner, "WhSup " + suffix);

        UUID poId =
                createAndApprovePo(owner, supplierId, wh.getId(), variant.getId(), 10, "400.00");
        UUID poLineId =
                UUID.fromString(getPoDetail(owner, poId).get("lines").get(0).get("id").asText());

        Cookie whReceiver =
                createAndSignInStaff("whrcv_" + suffix, wh.getId(), List.of(Permission.PO_RECEIVE));

        // Warehouse receiver without PO_APPROVE attempting to send unitCost -> 403 FORBIDDEN
        assertForbidden(
                mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .with(CsrfTestSupport.csrf())
                                .cookie(whReceiver)
                                .header("Idempotency-Key", "rcv-override-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "lines": [{"poLineId": "%s", "quantity": 4, "unitCost": 350.00}]
                                        }
                                        """
                                                .formatted(poLineId))));

        // Receiving without unitCost succeeds at PO line price (400.00) with zero money keys in
        // response
        MvcResult rcvRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/receipts")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(whReceiver)
                                        .header("Idempotency-Key", "rcv-wh-" + suffix)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "lines": [{"poLineId": "%s", "quantity": 4}]
                                                }
                                                """
                                                        .formatted(poLineId)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.poStatus").value("PARTIALLY_RECEIVED"))
                        .andReturn();
        JsonNode rcvJson = objectMapper.readTree(rcvRes.getResponse().getContentAsString());
        assertFalse(rcvJson.has("totalValue"));
        JsonNode rcvLine = rcvJson.get("lines").get(0);
        assertFalse(rcvLine.has("unitCost"));
        assertFalse(rcvLine.has("poUnitCost"));
        assertFalse(rcvLine.has("lineTotal"));

        UUID receiptId = UUID.fromString(rcvJson.get("id").asText());
        // Ledger still got 4 * 400 = 1600.00
        List<SupplierLedgerEntry> entries =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        assertEquals(1, entries.size());
        assertEquals(new BigDecimal("1600.00"), entries.get(0).getAmount());

        // GET /goods-receipts/{id} as whReceiver also hides all money keys
        MvcResult getReceiptRes =
                mockMvc.perform(get("/api/v1/goods-receipts/" + receiptId).cookie(whReceiver))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode getReceiptJson =
                objectMapper.readTree(getReceiptRes.getResponse().getContentAsString());
        assertFalse(getReceiptJson.has("totalValue"));
        assertFalse(getReceiptJson.get("lines").get(0).has("unitCost"));
        assertFalse(getReceiptJson.get("lines").get(0).has("poUnitCost"));
        assertFalse(getReceiptJson.get("lines").get(0).has("lineTotal"));

        // Close short: denied for whReceiver, requires note for owner, transitions
        // PARTIALLY_RECEIVED -> CLOSED_SHORT
        assertForbidden(
                mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/close-short")
                                .with(CsrfTestSupport.csrf())
                                .cookie(whReceiver)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Remaining cancelled\"}")));

        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/close-short")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"   \"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("REASON_REQUIRED"));

        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/close-short")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Supplier discontinued remaining 6\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED_SHORT"));

        // Close short again -> INVALID_TRANSITION
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/close-short")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Again\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("INVALID_TRANSITION"));
    }

    @Test
    @DisplayName(
            "quick purchase creates PO, receipt, stock, cost history, and ledger atomically and rolls back completely on failure")
    void quickPurchaseAtomicAndRollback() throws Exception {
        Cookie owner = signIn("owner");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        ProductVariant activeVariant = createProductAndVariant("QP-OK-" + suffix, "900.00");
        ProductVariant inactiveVariant = createProductAndVariant("QP-INACT-" + suffix, "900.00");
        inactiveVariant.setActive(false);
        variantRepository.save(inactiveVariant);

        UUID supplierId = createSupplier(owner, "Quick Sup " + suffix);

        // Staff missing PO_APPROVE cannot run quick purchase
        Cookie noApprove =
                createAndSignInStaff(
                        "qp_noapp_" + suffix,
                        wh.getId(),
                        List.of(Permission.PO_CREATE, Permission.PO_RECEIVE));
        assertForbidden(
                mockMvc.perform(
                        post("/api/v1/purchase-orders/quick")
                                .with(CsrfTestSupport.csrf())
                                .cookie(noApprove)
                                .header("Idempotency-Key", "qp-forbid-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "supplierId": "%s",
                                          "destinationLocationId": "%s",
                                          "lines": [{"variantId": "%s", "quantity": 5, "unitCost": 450.00}]
                                        }
                                        """
                                                .formatted(
                                                        supplierId,
                                                        wh.getId(),
                                                        activeVariant.getId()))));

        // Staff holding all three (PO_CREATE + PO_APPROVE + PO_RECEIVE at WH) CAN run quick
        // purchase
        Cookie quickStaff =
                createAndSignInStaff(
                        "qp_full_" + suffix,
                        wh.getId(),
                        List.of(
                                Permission.SUPPLIER_VIEW,
                                Permission.PO_CREATE,
                                Permission.PO_APPROVE,
                                Permission.PO_RECEIVE));

        String qpKey = "qp-ok-" + suffix;
        String qpPayload =
                """
                {
                  "supplierId": "%s",
                  "destinationLocationId": "%s",
                  "challanNumber": "QCH-%s",
                  "note": "Walk-in restock",
                  "lines": [{"variantId": "%s", "quantity": 5, "unitCost": 450.00}]
                }
                """
                        .formatted(supplierId, wh.getId(), suffix, activeVariant.getId());

        MvcResult qpRes =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/quick")
                                        .with(CsrfTestSupport.csrf())
                                        .cookie(quickStaff)
                                        .header("Idempotency-Key", qpKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(qpPayload))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.status").value("RECEIVED"))
                        .andExpect(jsonPath("$.totalValue").value(2250.00))
                        .andExpect(jsonPath("$.purchaseOrder.source").value("QUICK"))
                        .andReturn();
        JsonNode qpJson = objectMapper.readTree(qpRes.getResponse().getContentAsString());
        UUID qpPoId = UUID.fromString(qpJson.get("id").asText());

        // Idempotent replay returns 200 OK with same PO & receipt
        mockMvc.perform(
                        post("/api/v1/purchase-orders/quick")
                                .with(CsrfTestSupport.csrf())
                                .cookie(quickStaff)
                                .header("Idempotency-Key", qpKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(qpPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(qpPoId.toString()));

        // Stock, cost history, ledger, and QUICK_PURCHASE_RECORDED audit created
        assertEquals(5, inventoryService.balanceOf(wh.getId(), activeVariant.getId()).getOnHand());
        assertEquals(
                new BigDecimal("450.00"),
                costHistoryRepository.findLatest(activeVariant.getId()).orElseThrow().getValue());
        List<SupplierLedgerEntry> entries =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        assertEquals(1, entries.size());
        assertEquals(new BigDecimal("2250.00"), entries.get(0).getAmount());
        assertTrue(
                auditLogRepository.findAll().stream()
                        .anyMatch(
                                a ->
                                        AuditAction.QUICK_PURCHASE_RECORDED
                                                        .name()
                                                        .equals(a.getAction())
                                                && qpPoId.toString().equals(a.getEntityId())));

        // Atomic rollback test: second line is inactive -> nothing persisted
        long poCountBefore = purchaseOrderRepository.count();
        long ledgerCountBefore = ledgerEntryRepository.count();
        mockMvc.perform(
                        post("/api/v1/purchase-orders/quick")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner)
                                .header("Idempotency-Key", "qp-fail-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "supplierId": "%s",
                                          "destinationLocationId": "%s",
                                          "lines": [
                                            {"variantId": "%s", "quantity": 3, "unitCost": 460.00},
                                            {"variantId": "%s", "quantity": 2, "unitCost": 460.00}
                                          ]
                                        }
                                        """
                                                .formatted(
                                                        supplierId,
                                                        wh.getId(),
                                                        activeVariant.getId(),
                                                        inactiveVariant.getId())))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("PO_LINE_INVALID"));

        assertEquals(poCountBefore, purchaseOrderRepository.count());
        assertEquals(ledgerCountBefore, ledgerEntryRepository.count());
        assertEquals(5, inventoryService.balanceOf(wh.getId(), activeVariant.getId()).getOnHand());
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

    private UUID createAndApprovePo(
            Cookie owner,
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
                                        .cookie(owner)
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
        UUID poId =
                UUID.fromString(
                        objectMapper
                                .readTree(res.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .with(CsrfTestSupport.csrf())
                                .cookie(owner))
                .andExpect(status().isOk());
        return poId;
    }

    private JsonNode getPoDetail(Cookie cookie, UUID poId) throws Exception {
        MvcResult res =
                mockMvc.perform(get("/api/v1/purchase-orders/" + poId).cookie(cookie))
                        .andExpect(status().isOk())
                        .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private ProductVariant createProductAndVariant(String code, String sellingPrice) {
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
                                new BigDecimal(sellingPrice),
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
