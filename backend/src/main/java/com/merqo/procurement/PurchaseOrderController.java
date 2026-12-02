package com.merqo.procurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.user.CurrentUserService;

/**
 * REST endpoints for purchase order creation, editing, lifecycle transitions, and WhatsApp message
 * generation.
 */
@RestController
@RequestMapping("/api/v1/purchase-orders")
@Tag(name = "Purchase Orders", description = "Purchase order lifecycle and messaging")
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;
    private final CurrentUserService currentUserService;

    public PurchaseOrderController(
            PurchaseOrderService purchaseOrderService, CurrentUserService currentUserService) {
        this.purchaseOrderService = purchaseOrderService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    @Operation(summary = "List purchase orders")
    public List<Map<String, Object>> list(
            @RequestParam(required = false) PurchaseOrderStatus status,
            @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) UUID destinationLocationId,
            @RequestParam(required = false) UUID destinationId,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate) {
        AccessContext context = currentUserService.requireAccessContext();
        UUID effectiveDest = destinationLocationId != null ? destinationLocationId : destinationId;
        return purchaseOrderService.listPurchaseOrders(
                context, status, supplierId, effectiveDest, q, fromDate, toDate);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get purchase order detail")
    public Map<String, Object> get(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return purchaseOrderService.getPurchaseOrder(context, id);
    }

    @PostMapping
    @Operation(summary = "Create draft purchase order")
    public ResponseEntity<Map<String, Object>> create(@Valid @RequestBody SavePoRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        Map<String, Object> created =
                purchaseOrderService.createDraft(context, toServiceInput(request));
        return ResponseEntity.status(201).body(created);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update draft purchase order")
    public Map<String, Object> update(
            @PathVariable UUID id, @Valid @RequestBody SavePoRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return purchaseOrderService.updateDraft(context, id, toServiceInput(request));
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve draft purchase order")
    public Map<String, Object> approve(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return purchaseOrderService.approve(context, id, null);
    }

    @PostMapping("/{id}/mark-sent")
    @Operation(summary = "Mark approved purchase order as sent")
    public Map<String, Object> markSent(
            @PathVariable UUID id, @RequestBody(required = false) MarkSentRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        PurchaseOrder.SentVia via =
                request == null || request.via() == null
                        ? PurchaseOrder.SentVia.WHATSAPP
                        : request.via();
        String note = request == null ? null : request.note();
        return purchaseOrderService.markSent(context, id, via, note, null);
    }

    @PostMapping("/{id}/cancel")
    @Operation(summary = "Cancel purchase order before any receipt")
    public Map<String, Object> cancel(
            @PathVariable UUID id, @RequestBody(required = false) CancelPoRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        String reason = request == null ? null : request.reason();
        String note = request == null ? null : request.note();
        return purchaseOrderService.cancel(context, id, reason, note, null);
    }

    @GetMapping("/{id}/message")
    @Operation(summary = "Generate WhatsApp and call message for a purchase order")
    public Map<String, Object> message(
            @PathVariable UUID id,
            @RequestParam(required = false, defaultValue = "false") boolean includePrices) {
        AccessContext context = currentUserService.requireAccessContext();
        return purchaseOrderService.buildMessage(context, id, includePrices);
    }

    private PurchaseOrderService.SavePoInput toServiceInput(SavePoRequest request) {
        List<PurchaseOrderService.PoLineInput> lines =
                request.lines() == null
                        ? List.of()
                        : request.lines().stream()
                                .map(
                                        l ->
                                                new PurchaseOrderService.PoLineInput(
                                                        l.variantId(), l.quantity(), l.unitCost()))
                                .toList();
        return new PurchaseOrderService.SavePoInput(
                request.supplierId(),
                request.destinationLocationId(),
                request.expectedDate(),
                request.note(),
                request.source(),
                lines,
                null);
    }

    public record SavePoRequest(
            @NotNull UUID supplierId,
            @NotNull UUID destinationLocationId,
            LocalDate expectedDate,
            String note,
            PurchaseOrder.Source source,
            List<PoLineRequest> lines) {}

    public record PoLineRequest(@NotNull UUID variantId, int quantity, BigDecimal unitCost) {}

    public record MarkSentRequest(PurchaseOrder.SentVia via, String note) {}

    public record CancelPoRequest(String reason, String note) {}
}
