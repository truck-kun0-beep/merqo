package com.merqo.procurement;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.common.web.PageRequest;
import com.merqo.user.CurrentUserService;

/**
 * REST endpoints for product-to-supplier lookup, purchase price history and trends, deterministic
 * restock suggestions, and procurement count summaries.
 */
@RestController
@Tag(
        name = "Procurement Search & Suggestions",
        description = "Supplier lookup, purchase price history, restock suggestions, and summary")
public class ProcurementController {

    private final ProcurementSearchService searchService;
    private final CurrentUserService currentUserService;

    public ProcurementController(
            ProcurementSearchService searchService, CurrentUserService currentUserService) {
        this.searchService = searchService;
        this.currentUserService = currentUserService;
    }

    @GetMapping("/api/v1/suppliers/search-by-product")
    @Operation(summary = "Search suppliers and purchase price statistics by product or barcode")
    public Map<String, Object> searchByProduct(@RequestParam String q) {
        AccessContext context = currentUserService.requireAccessContext();
        return searchService.searchByProduct(context, q);
    }

    @GetMapping("/api/v1/catalog/variants/{id}/purchase-history")
    @Operation(summary = "Get purchase price history, stats, and trend for a variant")
    public Map<String, Object> variantPurchaseHistory(
            @PathVariable UUID id,
            @RequestParam(required = false) UUID supplierId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        AccessContext context = currentUserService.requireAccessContext();
        PageRequest pageRequest = PageRequest.of(page, size, "createdAt", PageRequest.DESC);
        return searchService.getVariantPurchaseHistory(
                context, id, supplierId, fromDate, toDate, pageRequest.toUnsortedSpring());
    }

    @GetMapping("/api/v1/suppliers/{id}/purchase-history")
    @Operation(summary = "Get purchase history across all products for a supplier")
    public Map<String, Object> supplierPurchaseHistory(
            @PathVariable UUID id,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate fromDate,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate toDate,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        AccessContext context = currentUserService.requireAccessContext();
        PageRequest pageRequest = PageRequest.of(page, size, "createdAt", PageRequest.DESC);
        return searchService.getSupplierPurchaseHistory(
                context, id, q, fromDate, toDate, pageRequest.toUnsortedSpring());
    }

    @GetMapping("/api/v1/procurement/restock-suggestions")
    @Operation(summary = "Get deterministic restock suggestions for a location grouped by supplier")
    public Map<String, Object> restockSuggestions(@RequestParam(required = false) UUID locationId) {
        AccessContext context = currentUserService.requireAccessContext();
        return searchService.getRestockSuggestions(context, locationId);
    }

    @GetMapping("/api/v1/procurement/summary")
    @Operation(summary = "Get procurement count summary scoped to caller permissions")
    public Map<String, Object> summary() {
        AccessContext context = currentUserService.requireAccessContext();
        return searchService.getSummary(context);
    }
}
