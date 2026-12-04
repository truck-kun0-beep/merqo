package com.merqo.procurement;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.merqo.access.AccessContext;
import com.merqo.common.web.PageRequest;
import com.merqo.common.web.PageResponse;
import com.merqo.user.CurrentUserService;

/**
 * REST endpoints for supplier master profiles, categories, product links, and restock messages.
 *
 * <p>Responsibility: translate HTTP requests into calls on {@link SupplierService} using the
 * authenticated caller's {@link AccessContext}.
 */
@RestController
@RequestMapping("/api/v1/suppliers")
@Tag(name = "Suppliers", description = "Supplier directory, categories, and product links")
public class SupplierController {

    private final SupplierService supplierService;
    private final CurrentUserService currentUserService;

    public SupplierController(
            SupplierService supplierService, CurrentUserService currentUserService) {
        this.supplierService = supplierService;
        this.currentUserService = currentUserService;
    }

    @GetMapping
    @Operation(summary = "List suppliers")
    public List<Map<String, Object>> list(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID categoryId,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean activeOnly) {
        AccessContext context = currentUserService.requireAccessContext();
        Boolean effectiveActive =
                active != null ? active : (Boolean.TRUE.equals(activeOnly) ? Boolean.TRUE : null);
        return supplierService.listSuppliers(context, q, categoryId, effectiveActive);
    }

    @PostMapping
    @Operation(summary = "Create supplier")
    public ResponseEntity<Map<String, Object>> create(
            @Valid @RequestBody SaveSupplierRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        Map<String, Object> created =
                supplierService.createSupplier(
                        context,
                        new SupplierService.SaveSupplierInput(
                                request.name(),
                                request.businessName(),
                                request.contactName(),
                                request.phone(),
                                request.whatsappNumber(),
                                request.email(),
                                request.address(),
                                request.notes(),
                                request.paymentTermsDays(),
                                request.categoryIds(),
                                null));
        return ResponseEntity.status(201).body(created);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get supplier detail")
    public Map<String, Object> get(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.getSupplier(context, id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update supplier")
    public Map<String, Object> update(
            @PathVariable UUID id, @Valid @RequestBody SaveSupplierRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.updateSupplier(
                context,
                id,
                new SupplierService.SaveSupplierInput(
                        request.name(),
                        request.businessName(),
                        request.contactName(),
                        request.phone(),
                        request.whatsappNumber(),
                        request.email(),
                        request.address(),
                        request.notes(),
                        request.paymentTermsDays(),
                        request.categoryIds(),
                        null));
    }

    @PostMapping("/{id}/activate")
    @Operation(summary = "Activate supplier")
    public Map<String, Object> activate(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.activateSupplier(context, id);
    }

    @PostMapping("/{id}/deactivate")
    @Operation(summary = "Deactivate supplier")
    public Map<String, Object> deactivate(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.deactivateSupplier(context, id);
    }

    @PutMapping("/{id}/categories")
    @Operation(summary = "Replace supplier categories")
    public List<Map<String, Object>> replaceCategories(
            @PathVariable UUID id, @RequestBody ReplaceCategoriesRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.replaceCategories(
                context, id, request == null ? List.of() : request.categoryIds());
    }

    @GetMapping("/{id}/products")
    @Operation(summary = "List products linked to a supplier")
    public List<Map<String, Object>> listProducts(@PathVariable UUID id) {
        AccessContext context = currentUserService.requireAccessContext();
        return supplierService.listSupplierProducts(context, id);
    }

    @GetMapping("/{id}/orderable-variants")
    @Operation(
            summary =
                    "Search active variants linked to or previously received from a supplier (or all active variants with includeAll=true)")
    public PageResponse<Map<String, Object>> listOrderableVariants(
            @PathVariable UUID id,
            @RequestParam(required = false) String q,
            @RequestParam(required = false, defaultValue = "false") boolean includeAll,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        AccessContext context = currentUserService.requireAccessContext();
        PageRequest pageRequest = PageRequest.of(page, size, "id", PageRequest.ASC);
        return supplierService.listOrderableVariants(
                context, id, q, includeAll, pageRequest.toSpring());
    }

    @PutMapping("/{id}/products/{variantId}")
    @Operation(summary = "Link or update a variant for a supplier")
    public Map<String, Object> upsertProductLink(
            @PathVariable UUID id,
            @PathVariable UUID variantId,
            @RequestBody UpsertLinkRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        UpsertLinkRequest safe =
                request == null ? new UpsertLinkRequest(null, null, null, null, null) : request;
        Boolean preferred = safe.preferred() != null ? safe.preferred() : safe.isPreferred();
        return supplierService.upsertSupplierProduct(
                context,
                id,
                variantId,
                new SupplierService.UpsertLinkInput(
                        safe.supplierSku(), safe.agreedUnitCost(), safe.leadTimeDays(), preferred));
    }

    @DeleteMapping("/{id}/products/{variantId}")
    @Operation(summary = "Unlink a variant from a supplier")
    public ResponseEntity<Void> removeProductLink(
            @PathVariable UUID id, @PathVariable UUID variantId) {
        AccessContext context = currentUserService.requireAccessContext();
        supplierService.removeSupplierProduct(context, id, variantId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/restock-message")
    @Operation(summary = "Build a WhatsApp or call inquiry message for a supplier without a PO")
    public Map<String, Object> restockMessage(
            @PathVariable UUID id, @Valid @RequestBody RestockMessageRequest request) {
        AccessContext context = currentUserService.requireAccessContext();
        List<SupplierService.RestockMessageLineInput> lines =
                request.lines() == null
                        ? List.of()
                        : request.lines().stream()
                                .map(
                                        l ->
                                                new SupplierService.RestockMessageLineInput(
                                                        l.variantId(), l.quantity(), l.unitCost()))
                                .toList();
        return supplierService.buildRestockMessage(
                context,
                id,
                new SupplierService.RestockMessageInput(lines, request.includePrices()));
    }

    public record SaveSupplierRequest(
            @NotBlank String name,
            String businessName,
            String contactName,
            String phone,
            String whatsappNumber,
            String email,
            String address,
            String notes,
            Integer paymentTermsDays,
            List<UUID> categoryIds) {}

    public record ReplaceCategoriesRequest(List<UUID> categoryIds) {}

    public record UpsertLinkRequest(
            String supplierSku,
            BigDecimal agreedUnitCost,
            Integer leadTimeDays,
            Boolean preferred,
            Boolean isPreferred) {}

    public record RestockMessageRequest(
            @NotNull List<RestockMessageLineRequest> lines, Boolean includePrices) {}

    public record RestockMessageLineRequest(
            @NotNull UUID variantId, int quantity, BigDecimal unitCost) {}
}
