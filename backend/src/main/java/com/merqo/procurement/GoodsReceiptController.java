package com.merqo.procurement;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.user.CurrentUserService;

/** REST endpoints for listing and reading append-only goods receipts (GRNs). */
@RestController
@RequestMapping("/api/v1/goods-receipts")
@Tag(name = "Goods Receipts", description = "Query append-only goods receipts")
public class GoodsReceiptController {

    private final ReceivingService receivingService;
    private final CurrentUserService currentUserService;

    public GoodsReceiptController(
            ReceivingService receivingService, CurrentUserService currentUserService) {
        this.receivingService = receivingService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    @Operation(summary = "List goods receipts within caller visibility and scope")
    public List<Map<String, Object>> list(
            @RequestParam(required = false) UUID purchaseOrderId,
            @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate) {
        AccessContext context = currentUserService.requireAccessContext();
        return receivingService.listReceipts(
                context, purchaseOrderId, supplierId, locationId, fromDate, toDate);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get goods receipt detail")
    public Map<String, Object> get(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return receivingService.getReceipt(context, id);
    }
}
