package com.merqo.procurement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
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

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.pos.PosIntegrationSupport;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;

/**
 * Slice G concurrency and mathematical invariant tests on real PostgreSQL: parallel racing requests
 * using {@link ExecutorService} and {@link CountDownLatch}, plus mixed-sequence ledger, PO, stock,
 * and aging invariants.
 */
class ProcurementConcurrencyAndInvariantsIntegrationTest extends PosIntegrationSupport {

    @Autowired private ObjectMapper json;
    @Autowired private PurchaseOrderLineRepository poLineRepository;
    @Autowired private ReceivingService receivingService;

    @Test
    @DisplayName(
            "concurrency: two receipts for last outstanding qty with different keys yield one winner")
    void concurrentReceiptsForLastOutstandingQuantity_onlyOneSucceeds() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("CONREC", "500.00", "200.00");
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConRec Sup " + suffix);
        UUID poId =
                createAndApprovePo(
                        owner, supId, whId, fx.variant().getId(), 5, new BigDecimal("200"));
        UUID poLineId =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst().getId();

        List<Outcome> outcomes =
                runConcurrently(
                        () -> postReceipt(owner, poId, poLineId, 5, "conrec-k1-" + suffix),
                        () -> postReceipt(owner, poId, poLineId, 5, "conrec-k2-" + suffix));

        long successes = outcomes.stream().filter(o -> o.status == 201).count();
        long rejections =
                outcomes.stream()
                        .filter(
                                o ->
                                        (o.status == 409 || o.status == 422)
                                                && ("RECEIPT_EXCEEDS_ORDERED".equals(o.errorCode)
                                                        || "PO_NOT_RECEIVABLE".equals(o.errorCode)
                                                        || "INVALID_TRANSITION"
                                                                .equals(o.errorCode)))
                        .count();
        assertEquals(1, successes, "Expected exactly 1 winning receipt, got " + outcomes);
        assertEquals(1, rejections, "Expected 1 rejection, got " + outcomes);

        Integer totalReceived =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(quantity), 0) FROM goods_receipt_lines WHERE purchase_order_line_id = ?",
                        Integer.class,
                        poLineId);
        assertEquals(5, totalReceived);
    }

    @Test
    @DisplayName("concurrency: same idempotency key twice in parallel produces one receipt")
    void concurrentReceiptsWithSameIdempotencyKey_returnsSingleReceipt() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("CONIDM", "500.00", "200.00");
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConIdm Sup " + suffix);
        UUID poId =
                createAndApprovePo(
                        owner, supId, whId, fx.variant().getId(), 6, new BigDecimal("200"));
        UUID poLineId =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst().getId();

        String sameKey = "same-rec-key-" + suffix;
        List<Outcome> outcomes =
                runConcurrently(
                        () -> postReceipt(owner, poId, poLineId, 4, sameKey),
                        () -> postReceipt(owner, poId, poLineId, 4, sameKey));

        for (Outcome o : outcomes) {
            assertTrue(
                    o.status == 200 || o.status == 201,
                    "Unexpected status for concurrent same-key receipt: " + o);
        }
        Integer receiptCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM goods_receipts WHERE purchase_order_id = ?",
                        Integer.class,
                        poId);
        assertEquals(1, receiptCount);
        Integer movementCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM stock_movements WHERE variant_id = ? AND movement_type = 'PURCHASE_RECEIPT'",
                        Integer.class,
                        fx.variant().getId());
        assertEquals(1, movementCount);
    }

    @Test
    @DisplayName("concurrency: receipt racing cancel leaves consistent PO and stock state")
    void concurrentReceiptAndCancel_leavesConsistentState() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("CONRCN", "500.00", "200.00");
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConRcn Sup " + suffix);
        UUID poId =
                createAndApprovePo(
                        owner, supId, whId, fx.variant().getId(), 5, new BigDecimal("200"));
        UUID poLineId =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst().getId();

        List<Outcome> outcomes =
                runConcurrently(
                        () -> postReceipt(owner, poId, poLineId, 5, "rcn-rec-" + suffix),
                        () -> postCancel(owner, poId, "Race cancel"));

        Outcome recOutcome = outcomes.get(0);
        Outcome cancelOutcome = outcomes.get(1);
        String finalStatus =
                jdbcTemplate.queryForObject(
                        "SELECT status FROM purchase_orders WHERE id = ?", String.class, poId);
        Integer receiptCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM goods_receipts WHERE purchase_order_id = ?",
                        Integer.class,
                        poId);

        if (recOutcome.status == 201) {
            assertEquals("RECEIVED", finalStatus);
            assertEquals(1, receiptCount);
            assertTrue(cancelOutcome.status == 409 || cancelOutcome.status == 422);
        } else {
            assertEquals(200, cancelOutcome.status);
            assertEquals("CANCELLED", finalStatus);
            assertEquals(0, receiptCount);
            assertTrue(recOutcome.status == 409 || recOutcome.status == 422);
        }
    }

    @Test
    @DisplayName("concurrency: two approvals of same draft PO give one success and one rejection")
    void concurrentApprovalsOfSameDraft_onlyOneSucceeds() throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        ProductFixture fx = createProductFixture("CONAPP", "500.00", "200.00");
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConApp Sup " + suffix);
        UUID poId =
                createDraftPo(owner, supId, whId, fx.variant().getId(), 5, new BigDecimal("200"));

        List<Outcome> outcomes =
                runConcurrently(() -> postApprove(owner, poId), () -> postApprove(owner, poId));

        long successes = outcomes.stream().filter(o -> o.status == 200).count();
        long rejections =
                outcomes.stream()
                        .filter(
                                o ->
                                        (o.status == 409 || o.status == 422)
                                                && "INVALID_TRANSITION".equals(o.errorCode))
                        .count();
        assertEquals(1, successes, "Expected 1 approval win, got " + outcomes);
        assertEquals(1, rejections, "Expected 1 INVALID_TRANSITION, got " + outcomes);
    }

    @Test
    @DisplayName("concurrency: two suppliers created with same name yield one winner and one 409")
    void concurrentCreateSupplierWithSameName_onlyOneSucceeds() throws Exception {
        String suffix = shortId();
        Cookie owner = signIn("owner");
        String dupName = "Concurrent Dup Supplier " + suffix;

        List<Outcome> outcomes =
                runConcurrently(
                        () -> postSupplier(owner, dupName), () -> postSupplier(owner, dupName));

        long created = outcomes.stream().filter(o -> o.status == 201).count();
        long conflicts = outcomes.stream().filter(o -> o.status == 409).count();
        assertEquals(1, created, "Expected 1 supplier created, got " + outcomes);
        assertEquals(1, conflicts, "Expected 1 409 conflict, got " + outcomes);
    }

    @Test
    @DisplayName("concurrency: two identical payments with same idempotency key create one entry")
    void concurrentPaymentsWithSameIdempotencyKey_returnsSingleEntry() throws Exception {
        String suffix = shortId();
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConPayKey Sup " + suffix);
        String key = "pay-idem-" + suffix;

        List<Outcome> outcomes =
                runConcurrently(
                        () ->
                                postPayment(
                                        owner,
                                        supId,
                                        "CASH",
                                        "250.00",
                                        null,
                                        "Concurrent cash",
                                        key),
                        () ->
                                postPayment(
                                        owner,
                                        supId,
                                        "CASH",
                                        "250.00",
                                        null,
                                        "Concurrent cash",
                                        key));

        for (Outcome o : outcomes) {
            assertTrue(o.status == 200 || o.status == 201, "Unexpected payment status: " + o);
        }
        Integer count =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM supplier_ledger_entries WHERE supplier_id = ?",
                        Integer.class,
                        supId);
        assertEquals(1, count);
    }

    @Test
    @DisplayName("concurrency: two payments with same reference create one entry and one 409")
    void concurrentPaymentsWithSameReference_onlyOneSucceeds() throws Exception {
        String suffix = shortId();
        Cookie owner = signIn("owner");
        UUID supId = createSupplier(owner, "ConPayRef Sup " + suffix);
        String ref = "BKASH-" + suffix.toUpperCase();

        List<Outcome> outcomes =
                runConcurrently(
                        () ->
                                postPayment(
                                        owner,
                                        supId,
                                        "BKASH",
                                        "150.00",
                                        ref,
                                        "Ref 1",
                                        "pay-ref-k1-" + suffix),
                        () ->
                                postPayment(
                                        owner,
                                        supId,
                                        "BKASH",
                                        "150.00",
                                        ref,
                                        "Ref 2",
                                        "pay-ref-k2-" + suffix));

        long created = outcomes.stream().filter(o -> o.status == 201).count();
        long conflicts =
                outcomes.stream()
                        .filter(o -> o.status == 409 && "DUPLICATE_REFERENCE".equals(o.errorCode))
                        .count();
        assertEquals(1, created, "Expected 1 payment win, got " + outcomes);
        assertEquals(1, conflicts, "Expected 1 DUPLICATE_REFERENCE, got " + outcomes);
    }

    @Test
    @DisplayName(
            "concurrency: two simultaneous set-preferred calls leave exactly one preferred supplier for variant")
    void concurrentSetPreferredSupplier_leavesExactlyOnePreferred() throws Exception {
        String suffix = shortId();
        ProductFixture fx = createProductFixture("CONPRF", "500.00", "200.00");
        Cookie owner = signIn("owner");
        UUID sup1 = createSupplier(owner, "Pref Sup 1 " + suffix);
        UUID sup2 = createSupplier(owner, "Pref Sup 2 " + suffix);

        List<Outcome> outcomes =
                runConcurrently(
                        () -> putPreferredLink(owner, sup1, fx.variant().getId()),
                        () -> putPreferredLink(owner, sup2, fx.variant().getId()));

        assertEquals(200, outcomes.get(0).status);
        assertEquals(200, outcomes.get(1).status);
        Integer preferredCount =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM supplier_variants WHERE variant_id = ? AND is_preferred = true",
                        Integer.class,
                        fx.variant().getId());
        assertEquals(1, preferredCount);
    }

    @Test
    @DisplayName(
            "concurrency: simultaneous purchase receipt and Phase 3 POS sale keep sum(movement deltas) == on_hand")
    void concurrentPurchaseReceiptAndPosSale_keepsMovementDeltaInvariant() throws Exception {
        String suffix = shortId();
        UUID dmId = locationId("DM");
        ProductFixture fx = createProductFixture("CONPOS", "600.00", "250.00");
        addOpeningStock(dmId, fx.variant().getId(), 10);

        Cookie owner = signIn("owner");
        Cookie dmCashier =
                createAndSignIn("conpos." + suffix, AccountType.STAFF, "CASHIER", dmId, null);
        openSession(dmCashier, dmId, "1000.00");

        UUID supId = createSupplier(owner, "ConPos Sup " + suffix);
        UUID poId =
                createAndApprovePo(
                        owner, supId, dmId, fx.variant().getId(), 10, new BigDecimal("250.00"));
        UUID poLineId =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst().getId();

        List<Outcome> outcomes =
                runConcurrently(
                        () -> postReceipt(owner, poId, poLineId, 10, "conpos-rec-" + suffix),
                        () -> postPosSale(dmCashier, dmId, fx.variant().getId(), 3));

        assertEquals(201, outcomes.get(0).status, "Receipt failed: " + outcomes.get(0));
        assertEquals(201, outcomes.get(1).status, "POS sale failed: " + outcomes.get(1));

        Integer movementDeltaSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(quantity_delta), 0) FROM stock_movements WHERE location_id = ? AND variant_id = ?",
                        Integer.class,
                        dmId,
                        fx.variant().getId());
        Integer onHand =
                jdbcTemplate.queryForObject(
                        "SELECT on_hand FROM inventory_balances WHERE location_id = ? AND variant_id = ?",
                        Integer.class,
                        dmId,
                        fx.variant().getId());
        assertEquals(17, onHand);
        assertEquals(onHand, movementDeltaSum);
    }

    @Test
    @DisplayName(
            "invariants: supplier_balance == sum(PURCHASE) - sum(payments) + sum(debits) - sum(credits) + opening; received <= ordered + tolerance; sum(PURCHASE_RECEIPT movements) == sum(receipt lines); sum(movement deltas) == on_hand; aging_buckets - advance == balance")
    void invariants_balance_poReceived_movements_onHand_and_aging_holdAfterMixedSequence()
            throws Exception {
        String suffix = shortId();
        UUID whId = locationId("WH");
        UUID dmId = locationId("DM");
        ProductFixture fx1 = createProductFixture("INV1", "900.00", "400.00");
        ProductFixture fx2 = createProductFixture("INV2", "650.00", "250.00");

        Cookie owner = signIn("owner");
        AccessContext ownerCtx = ownerContext();
        UUID supId = createSupplierWithTerms(owner, "Invariant Sup " + suffix, 10);

        // 1. Opening payable = 1000.00
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/opening-balance")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"type\":\"OPENING_PAYABLE\",\"amount\":1000.00,\"note\":\"Opening payable\"}"))
                .andExpect(status().isCreated());

        // 2. Old back-dated quick purchase 50 days ago (overdue 31-60 bucket): 4 * 400 = 1600.00
        Instant now = Instant.now();
        receivingService.quickPurchaseInternal(
                ownerCtx,
                new ReceivingService.QuickPurchaseInput(
                        supId,
                        whId,
                        null,
                        "INV-CH1-" + suffix,
                        "Old delivery",
                        List.of(
                                new ReceivingService.QuickPurchaseLineInput(
                                        fx1.variant().getId(), 4, new BigDecimal("400.00")))),
                "inv-qp1-" + suffix,
                now.minus(50, ChronoUnit.DAYS),
                null);

        // 3. Normal PO at DM (ordered 10 of fx2 @ 250): partial receive 6, then receive 5 (within
        // 10% tolerance: max 11, needs note)
        UUID poId =
                createAndApprovePo(
                        owner, supId, dmId, fx2.variant().getId(), 10, new BigDecimal("250.00"));
        UUID poLineId =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst().getId();
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "inv-rec1-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"poLineId\":\""
                                                + poLineId
                                                + "\",\"quantity\":6}]}"))
                .andExpect(status().isCreated());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/receipts")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "inv-rec2-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"lines\":[{\"poLineId\":\""
                                                + poLineId
                                                + "\",\"quantity\":5,\"note\":\"Extra unit sent\"}]}"))
                .andExpect(status().isCreated());

        // 4. Payments & adjustments: payment 1200 (BANK), debit adj 300, credit adj 150
        postPayment(
                owner,
                supId,
                "BANK",
                "1200.00",
                "BNK-" + suffix.toUpperCase(),
                "Part pay",
                "inv-pay1-" + suffix);
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/adjustments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "inv-adj-d-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"direction\":\"DEBIT\",\"amount\":300.00,\"note\":\"Freight charge\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(
                        post("/api/v1/suppliers/" + supId + "/adjustments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .header("Idempotency-Key", "inv-adj-c-" + suffix)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"direction\":\"CREDIT\",\"amount\":150.00,\"note\":\"Damaged return credit\"}"))
                .andExpect(status().isCreated());

        // Invariant 1: supplier balance == opening(1000) + purchases(1600 + 2750 = 4350) -
        // payments(1200) + debits(300) - credits(150) = 4300.00
        MvcResult ledgerRes =
                mockMvc.perform(get("/api/v1/suppliers/" + supId + "/ledger").cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode ledgerJson = json.readTree(ledgerRes.getResponse().getContentAsString());
        BigDecimal apiBalance = new BigDecimal(ledgerJson.get("currentBalance").asText());

        BigDecimal purchaseSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(total_value), 0) FROM goods_receipts WHERE supplier_id = ?",
                        BigDecimal.class,
                        supId);
        BigDecimal paymentSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(amount), 0) FROM supplier_ledger_entries WHERE supplier_id = ? AND entry_type = 'PAYMENT'",
                        BigDecimal.class,
                        supId);
        BigDecimal debitSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(amount), 0) FROM supplier_ledger_entries WHERE supplier_id = ? AND entry_type = 'ADJUSTMENT_DEBIT'",
                        BigDecimal.class,
                        supId);
        BigDecimal creditSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(amount), 0) FROM supplier_ledger_entries WHERE supplier_id = ? AND entry_type = 'ADJUSTMENT_CREDIT'",
                        BigDecimal.class,
                        supId);
        BigDecimal openingPayableSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(amount), 0) FROM supplier_ledger_entries WHERE supplier_id = ? AND entry_type = 'OPENING_PAYABLE'",
                        BigDecimal.class,
                        supId);
        BigDecimal openingAdvanceSum =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(amount), 0) FROM supplier_ledger_entries WHERE supplier_id = ? AND entry_type = 'OPENING_ADVANCE'",
                        BigDecimal.class,
                        supId);
        BigDecimal expectedBalance =
                purchaseSum
                        .subtract(paymentSum)
                        .add(debitSum)
                        .subtract(creditSum)
                        .add(openingPayableSum)
                        .subtract(openingAdvanceSum);
        assertEquals(0, expectedBalance.compareTo(apiBalance), "Balance invariant mismatch");
        assertEquals(0, new BigDecimal("4300.00").compareTo(apiBalance));

        // Invariant 2: for each PO line, received <= ordered + floor(ordered * 10%)
        Integer poLineOrdered =
                jdbcTemplate.queryForObject(
                        "SELECT quantity_ordered FROM purchase_order_lines WHERE id = ?",
                        Integer.class,
                        poLineId);
        Integer poLineReceived =
                jdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(quantity), 0) FROM goods_receipt_lines WHERE purchase_order_line_id = ?",
                        Integer.class,
                        poLineId);
        assertTrue(poLineReceived <= poLineOrdered + (poLineOrdered * 10) / 100);

        // Invariant 3: sum(PURCHASE_RECEIPT movements) == sum(goods_receipt_lines quantities) for
        // this supplier
        Integer receiptLineQtySum =
                jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(l.quantity), 0)
                        FROM goods_receipt_lines l
                        JOIN goods_receipts r ON r.id = l.goods_receipt_id
                        WHERE r.supplier_id = ?
                        """,
                        Integer.class,
                        supId);
        Integer movementQtySum =
                jdbcTemplate.queryForObject(
                        """
                        SELECT COALESCE(SUM(m.quantity_delta), 0)
                        FROM stock_movements m
                        JOIN goods_receipts r ON r.id = m.reference_id
                        WHERE r.supplier_id = ? AND m.movement_type = 'PURCHASE_RECEIPT'
                        """,
                        Integer.class,
                        supId);
        assertEquals(receiptLineQtySum, movementQtySum);

        // Invariant 4: sum(movement deltas) == on_hand for each balance touched
        for (UUID[] pair :
                new UUID[][] {
                    {whId, fx1.variant().getId()},
                    {dmId, fx2.variant().getId()}
                }) {
            Integer deltaSum =
                    jdbcTemplate.queryForObject(
                            "SELECT COALESCE(SUM(quantity_delta), 0) FROM stock_movements WHERE location_id = ? AND variant_id = ?",
                            Integer.class,
                            pair[0],
                            pair[1]);
            Integer onHand =
                    jdbcTemplate.queryForObject(
                            "SELECT on_hand FROM inventory_balances WHERE location_id = ? AND variant_id = ?",
                            Integer.class,
                            pair[0],
                            pair[1]);
            assertEquals(onHand, deltaSum);
        }

        // Invariant 5: aging bucket totals - advance == balance (or buckets + advance check)
        MvcResult payablesRes =
                mockMvc.perform(get("/api/v1/suppliers/payables?q=" + suffix).cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode supPayable =
                json.readTree(payablesRes.getResponse().getContentAsString())
                        .get("suppliers")
                        .get(0);
        BigDecimal notDue = new BigDecimal(supPayable.get("notDue").asText());
        BigDecimal b1 = new BigDecimal(supPayable.get("overdue1To30").asText());
        BigDecimal b2 = new BigDecimal(supPayable.get("overdue31To60").asText());
        BigDecimal b3 = new BigDecimal(supPayable.get("overdue61Plus").asText());
        BigDecimal advance = new BigDecimal(supPayable.get("advance").asText());
        BigDecimal bucketSum = notDue.add(b1).add(b2).add(b3);
        assertEquals(0, bucketSum.subtract(advance).compareTo(apiBalance));
    }

    private List<Outcome> runConcurrently(Callable<Outcome> task1, Callable<Outcome> task2)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            List<Future<Outcome>> futures = new ArrayList<>(2);
            for (Callable<Outcome> task : List.of(task1, task2)) {
                futures.add(
                        pool.submit(
                                () -> {
                                    ready.countDown();
                                    go.await(10, TimeUnit.SECONDS);
                                    return task.call();
                                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            List<Outcome> results = new ArrayList<>(2);
            for (Future<Outcome> f : futures) {
                results.add(f.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private Outcome postReceipt(
            Cookie actor, UUID poId, UUID poLineId, int qty, String idempotencyKey)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/receipts")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .header("Idempotency-Key", idempotencyKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"lines\":[{\"poLineId\":\""
                                                        + poLineId
                                                        + "\",\"quantity\":"
                                                        + qty
                                                        + "}]}"))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome postCancel(Cookie actor, UUID poId, String reason) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/cancel")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"reason\":\"" + reason + "\"}"))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome postApprove(Cookie actor, UUID poId) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/purchase-orders/" + poId + "/approve")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf()))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome postSupplier(Cookie actor, String name) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"" + name + "\"}"))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome postPayment(
            Cookie actor,
            UUID supId,
            String method,
            String amount,
            String ref,
            String note,
            String idempotencyKey)
            throws Exception {
        String refJson = ref == null ? "null" : "\"" + ref + "\"";
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers/" + supId + "/payments")
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .header("Idempotency-Key", idempotencyKey)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"method":"%s","amount":%s,"reference":%s,"note":"%s"}
                                                """
                                                        .formatted(method, amount, refJson, note)))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome putPreferredLink(Cookie actor, UUID supId, UUID variantId) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                put("/api/v1/suppliers/" + supId + "/products/" + variantId)
                                        .cookie(actor)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"preferred\":true}"))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome postPosSale(Cookie cashier, UUID locationId, UUID variantId, int qty)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/pos/sales")
                                        .cookie(cashier)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"locationId":"%s","lines":[{"variantId":"%s","quantity":%d}],"payment":{"method":"CASH","tendered":"5000.00"}}
                                                """
                                                        .formatted(locationId, variantId, qty)))
                        .andReturn();
        return toOutcome(res);
    }

    private Outcome toOutcome(MvcResult res) throws Exception {
        int status = res.getResponse().getStatus();
        String body = res.getResponse().getContentAsString();
        String errorCode = null;
        if (!body.isBlank()) {
            JsonNode tree = json.readTree(body);
            if (tree.has("errorCode") && !tree.get("errorCode").isNull()) {
                errorCode = tree.get("errorCode").asText();
            }
        }
        return new Outcome(status, errorCode);
    }

    private UUID createSupplier(Cookie owner, String name) throws Exception {
        return createSupplierWithTerms(owner, name, null);
    }

    private UUID createSupplierWithTerms(Cookie owner, String name, Integer termsDays)
            throws Exception {
        String termsPart = termsDays == null ? "" : ",\"paymentTermsDays\":" + termsDays;
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/suppliers")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"" + name + "\"" + termsPart + "}"))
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

    private UUID createAndApprovePo(
            Cookie actor,
            UUID supplierId,
            UUID destinationId,
            UUID variantId,
            int qty,
            BigDecimal unitCost)
            throws Exception {
        UUID poId = createDraftPo(actor, supplierId, destinationId, variantId, qty, unitCost);
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .cookie(actor)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        return poId;
    }

    private record Outcome(int status, String errorCode) {}
}
