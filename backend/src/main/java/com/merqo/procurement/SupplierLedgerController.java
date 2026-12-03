package com.merqo.procurement;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.procurement.domain.SupplierPaymentMethod;
import com.merqo.user.CurrentUserService;

/**
 * REST endpoints for supplier ledger entries, payments, adjustments, opening balances, and derived
 * payables aging.
 */
@RestController
@RequestMapping("/api/v1/suppliers")
@Tag(name = "Supplier Ledger", description = "Supplier payments, adjustments, and payables aging")
public class SupplierLedgerController {

    private final SupplierLedgerService ledgerService;
    private final CurrentUserService currentUserService;

    public SupplierLedgerController(
            SupplierLedgerService ledgerService, CurrentUserService currentUserService) {
        this.ledgerService = ledgerService;
        this.currentUserService = currentUserService;
    }

    @GetMapping("/payables")
    @Operation(summary = "Get derived supplier payables and FIFO aging buckets")
    public Map<String, Object> payables(
            @RequestParam(required = false, defaultValue = "false") boolean overdueOnly,
            @RequestParam(required = false) String q) {
        AccessContext context = currentUserService.requireAccessContext();
        return ledgerService.getPayables(context, overdueOnly, q);
    }

    @GetMapping("/{id}/ledger")
    @Operation(summary = "Get supplier ledger entries with running balance")
    public Map<String, Object> ledger(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return ledgerService.getLedger(context, id);
    }

    @PostMapping("/{id}/payments")
    @Operation(summary = "Record a payment to a supplier")
    public ResponseEntity<Map<String, Object>> recordPayment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PaymentRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        SupplierLedgerService.LedgerWriteOutcome outcome =
                ledgerService.recordPayment(
                        context,
                        id,
                        new SupplierLedgerService.PaymentInput(
                                request.method(),
                                request.amount(),
                                request.reference(),
                                request.note(),
                                request.purchaseOrderId()),
                        idempotencyKey);
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(outcome.body());
    }

    @PostMapping("/{id}/adjustments")
    @Operation(summary = "Record a debit or credit adjustment on a supplier ledger")
    public ResponseEntity<Map<String, Object>> recordAdjustment(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AdjustmentRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        SupplierLedgerService.LedgerWriteOutcome outcome =
                ledgerService.recordAdjustment(
                        context,
                        id,
                        new SupplierLedgerService.AdjustmentInput(
                                request.direction(), request.amount(), request.note()),
                        idempotencyKey);
        return ResponseEntity.status(outcome.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(outcome.body());
    }

    @PostMapping("/{id}/opening-balance")
    @Operation(summary = "Record owner-only opening balance on an empty supplier ledger")
    public ResponseEntity<Map<String, Object>> recordOpeningBalance(
            @PathVariable UUID id, @Valid @RequestBody OpeningBalanceRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        Map<String, Object> created =
                ledgerService.recordOpeningBalance(
                        context,
                        id,
                        new SupplierLedgerService.OpeningBalanceInput(
                                request.type(), request.amount(), request.note()));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    public record PaymentRequest(
            @NotNull SupplierPaymentMethod method,
            @NotNull BigDecimal amount,
            String reference,
            String note,
            UUID purchaseOrderId) {}

    public record AdjustmentRequest(
            @NotNull String direction, @NotNull BigDecimal amount, String note) {}

    public record OpeningBalanceRequest(
            @NotNull String type, @NotNull BigDecimal amount, String note) {}
}
