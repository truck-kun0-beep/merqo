package com.merqo.procurement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.common.web.PageResponse;
import com.merqo.procurement.domain.ContactLinks;
import com.merqo.procurement.domain.ProcurementRuleException;
import com.merqo.procurement.domain.ProcurementVisibility;
import com.merqo.procurement.domain.PurchaseMessageBuilder;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.domain.SupplierBalance;
import com.merqo.procurement.domain.SupplierPaymentRules;
import com.merqo.procurement.persistence.GoodsReceiptLine;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierCategory;
import com.merqo.procurement.persistence.SupplierCategoryRepository;
import com.merqo.procurement.persistence.SupplierLedgerEntry;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.procurement.persistence.SupplierVariant;
import com.merqo.procurement.persistence.SupplierVariantRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/**
 * Application service for supplier profiles, supplied categories, variant links, deactivation
 * guards, and supplier restock inquiry messages.
 *
 * <p>Responsibility: enforce {@code SUPPLIER_VIEW} and {@code SUPPLIER_MANAGE}, maintain at most
 * one preferred supplier per variant under concurrency, enforce money and ledger visibility rules,
 * and never log supplier phone numbers, WhatsApp numbers, or addresses.
 *
 * <p>OOP concept: <b>Facade &amp; Encapsulation</b> — coordinates repositories, domain policies
 * ({@link ContactLinks}, {@link PurchaseMessageBuilder}, {@link ProcurementVisibility}), and audit
 * logging behind a clean transactional boundary.
 */
@Service
public class SupplierService {

    private static final Set<PurchaseOrderStatus> OPEN_PO_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private final SupplierRepository supplierRepository;
    private final SupplierCategoryRepository supplierCategoryRepository;
    private final SupplierVariantRepository supplierVariantRepository;
    private final SupplierLedgerEntryRepository ledgerEntryRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final VariantBarcodeRepository barcodeRepository;
    private final VariantCostHistoryRepository costHistoryRepository;
    private final SettingService settingService;
    private final AuditService auditService;
    private final Clock clock;

    public SupplierService(
            SupplierRepository supplierRepository,
            SupplierCategoryRepository supplierCategoryRepository,
            SupplierVariantRepository supplierVariantRepository,
            SupplierLedgerEntryRepository ledgerEntryRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            CategoryRepository categoryRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            VariantBarcodeRepository barcodeRepository,
            VariantCostHistoryRepository costHistoryRepository,
            SettingService settingService,
            AuditService auditService,
            Clock clock) {
        this.supplierRepository = supplierRepository;
        this.supplierCategoryRepository = supplierCategoryRepository;
        this.supplierVariantRepository = supplierVariantRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.barcodeRepository = barcodeRepository;
        this.costHistoryRepository = costHistoryRepository;
        this.settingService = settingService;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Lists suppliers with optional search, category, and active-status filters. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSuppliers(
            AccessContext context, String q, UUID categoryId, Boolean active) {
        context.requireAnyGlobal(
                Permission.SUPPLIER_VIEW, Permission.PO_CREATE, Permission.PO_APPROVE);

        List<Supplier> all = supplierRepository.findAllOrderedByName();
        if (all.isEmpty()) {
            return List.of();
        }

        Set<UUID> categorySupplierIds = null;
        if (categoryId != null) {
            categorySupplierIds = new LinkedHashSet<>();
            for (SupplierCategory sc : supplierCategoryRepository.findByCategoryId(categoryId)) {
                categorySupplierIds.add(sc.getSupplierId());
            }
        }

        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Supplier> filtered = new ArrayList<>();
        for (Supplier supplier : all) {
            if (active != null && supplier.isActive() != active) {
                continue;
            }
            if (categorySupplierIds != null && !categorySupplierIds.contains(supplier.getId())) {
                continue;
            }
            if (!needle.isEmpty() && !matchesQuery(supplier, needle)) {
                continue;
            }
            filtered.add(supplier);
        }

        if (filtered.isEmpty()) {
            return List.of();
        }

        List<UUID> supplierIds = filtered.stream().map(Supplier::getId).toList();
        Map<UUID, List<Map<String, Object>>> categoriesBySupplier =
                loadCategoriesBySupplier(supplierIds);

        boolean canSeeLedger = ProcurementVisibility.canSeeLedger(context);
        Map<UUID, SupplierBalance> balances = canSeeLedger ? loadBalances(supplierIds) : Map.of();

        List<Map<String, Object>> result = new ArrayList<>(filtered.size());
        for (Supplier supplier : filtered) {
            result.add(
                    toSupplierDto(
                            supplier,
                            categoriesBySupplier.getOrDefault(supplier.getId(), List.of()),
                            canSeeLedger ? balances.get(supplier.getId()) : null,
                            canSeeLedger,
                            null));
        }
        return result;
    }

    /**
     * Loads a single supplier with categories, product count, contact links, and ledger balance.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getSupplier(AccessContext context, UUID id) {
        context.requireGlobal(Permission.SUPPLIER_VIEW);
        Supplier supplier = requireSupplier(id);
        Map<UUID, List<Map<String, Object>>> categoriesBySupplier =
                loadCategoriesBySupplier(List.of(id));
        int productCount =
                supplierVariantRepository.findBySupplierIdOrderByUpdatedAtDesc(id).size();
        boolean canSeeLedger = ProcurementVisibility.canSeeLedger(context);
        SupplierBalance balance = canSeeLedger ? computeBalance(id) : null;
        return toSupplierDto(
                supplier,
                categoriesBySupplier.getOrDefault(id, List.of()),
                balance,
                canSeeLedger,
                productCount);
    }

    /** Creates a new active supplier profile and optional category links. */
    @Transactional
    public Map<String, Object> createSupplier(AccessContext context, SaveSupplierInput input) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        String name = requireValidName(input.name());
        validateTerms(input.paymentTermsDays());
        SupplierPaymentRules.rejectCardNumberInText(input.notes());

        if (supplierRepository.existsByNameIgnoreCase(name)) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_VALUE, "A supplier with this name already exists.");
        }

        Instant now = Instant.now(clock);
        Supplier supplier =
                new Supplier(
                        UUID.randomUUID(),
                        name,
                        ProcurementFormatting.trimToNull(input.businessName()),
                        ProcurementFormatting.trimToNull(input.contactName()),
                        ProcurementFormatting.trimToNull(input.phone()),
                        ProcurementFormatting.trimToNull(input.whatsappNumber()),
                        ProcurementFormatting.trimToNull(input.email()),
                        ProcurementFormatting.trimToNull(input.address()),
                        ProcurementFormatting.trimToNull(input.notes()),
                        input.paymentTermsDays(),
                        context.getUserId(),
                        now);
        if (input.demoKey() != null && !input.demoKey().isBlank()) {
            supplier.setDemoKey(input.demoKey().trim());
        }

        try {
            supplierRepository.saveAndFlush(supplier);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_VALUE, "A supplier with this name already exists.");
        }

        List<Map<String, Object>> categories = List.of();
        if (input.categoryIds() != null && !input.categoryIds().isEmpty()) {
            categories = saveCategoryLinks(supplier.getId(), input.categoryIds());
        }

        auditService.record(
                new AuditEvent.Builder(AuditAction.SUPPLIER_CREATED, "suppliers")
                        .entityId(supplier.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("name", supplier.getName())
                        .added("businessName", supplier.getBusinessName())
                        .added("contactName", supplier.getContactName())
                        .added("paymentTermsDays", supplier.getPaymentTermsDays())
                        .added("isActive", true)
                        .build());

        boolean canSeeLedger = ProcurementVisibility.canSeeLedger(context);
        return toSupplierDto(
                supplier,
                categories,
                canSeeLedger ? SupplierBalance.fromEntries(List.of()) : null,
                canSeeLedger,
                0);
    }

    /** Updates an existing supplier profile without logging phone numbers or addresses. */
    @Transactional
    public Map<String, Object> updateSupplier(
            AccessContext context, UUID id, SaveSupplierInput input) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        Supplier supplier = requireSupplier(id);
        String name = requireValidName(input.name());
        validateTerms(input.paymentTermsDays());
        SupplierPaymentRules.rejectCardNumberInText(input.notes());

        if (supplierRepository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_VALUE, "A supplier with this name already exists.");
        }

        String oldName = supplier.getName();
        String oldBusinessName = supplier.getBusinessName();
        String oldContactName = supplier.getContactName();
        Integer oldTerms = supplier.getPaymentTermsDays();

        supplier.updateProfile(
                name,
                ProcurementFormatting.trimToNull(input.businessName()),
                ProcurementFormatting.trimToNull(input.contactName()),
                ProcurementFormatting.trimToNull(input.phone()),
                ProcurementFormatting.trimToNull(input.whatsappNumber()),
                ProcurementFormatting.trimToNull(input.email()),
                ProcurementFormatting.trimToNull(input.address()),
                ProcurementFormatting.trimToNull(input.notes()),
                input.paymentTermsDays(),
                Instant.now(clock));

        try {
            supplierRepository.saveAndFlush(supplier);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_VALUE, "A supplier with this name already exists.");
        }

        auditService.record(
                new AuditEvent.Builder(AuditAction.SUPPLIER_UPDATED, "suppliers")
                        .entityId(supplier.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .changed("name", oldName, supplier.getName())
                        .changed("businessName", oldBusinessName, supplier.getBusinessName())
                        .changed("contactName", oldContactName, supplier.getContactName())
                        .changed("paymentTermsDays", oldTerms, supplier.getPaymentTermsDays())
                        .build());

        return getSupplier(context, id);
    }

    /** Reactivates a deactivated supplier. */
    @Transactional
    public Map<String, Object> activateSupplier(AccessContext context, UUID id) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        Supplier supplier = requireSupplier(id);
        boolean wasActive = supplier.isActive();
        if (!wasActive) {
            supplier.setActive(true, Instant.now(clock));
            supplierRepository.save(supplier);
            auditService.record(
                    new AuditEvent.Builder(AuditAction.SUPPLIER_ACTIVATED, "suppliers")
                            .entityId(supplier.getId())
                            .actor(context.getUserId(), context.getUsername())
                            .changed("isActive", false, true)
                            .build());
        }
        return getSupplier(context, id);
    }

    /**
     * Deactivates a supplier when no open purchase orders exist and the derived ledger balance is
     * zero. Never reveals balance existence to callers without {@code canSeeLedger}.
     */
    @Transactional
    public Map<String, Object> deactivateSupplier(AccessContext context, UUID id) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        Supplier supplier = requireSupplier(id);

        if (purchaseOrderRepository.existsBySupplierIdAndStatusIn(id, OPEN_PO_STATUSES)) {
            throw new ProcurementRuleException(
                    ErrorCodes.SUPPLIER_HAS_OPEN_ORDERS,
                    409,
                    "Cannot deactivate supplier while open purchase orders exist.");
        }

        SupplierBalance balance = computeBalance(id);
        if (!balance.isZero()) {
            if (ProcurementVisibility.canSeeLedger(context)) {
                throw new ProcurementRuleException(
                        ErrorCodes.SUPPLIER_HAS_BALANCE,
                        409,
                        "Cannot deactivate supplier with a non-zero balance.");
            }
            throw new ProcurementRuleException(
                    ErrorCodes.CONFLICT,
                    409,
                    "This supplier cannot be deactivated right now. Please contact finance or the owner.");
        }

        if (supplier.isActive()) {
            supplier.setActive(false, Instant.now(clock));
            supplierRepository.save(supplier);
            auditService.record(
                    new AuditEvent.Builder(AuditAction.SUPPLIER_DEACTIVATED, "suppliers")
                            .entityId(supplier.getId())
                            .actor(context.getUserId(), context.getUsername())
                            .changed("isActive", true, false)
                            .build());
        }
        return getSupplier(context, id);
    }

    /** Replaces the categories supplied by a supplier. */
    @Transactional
    public List<Map<String, Object>> replaceCategories(
            AccessContext context, UUID supplierId, List<UUID> categoryIds) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        requireSupplier(supplierId);
        List<UUID> oldIds =
                supplierCategoryRepository.findBySupplierId(supplierId).stream()
                        .map(SupplierCategory::getCategoryId)
                        .toList();

        supplierCategoryRepository.deleteBySupplierId(supplierId);
        supplierCategoryRepository.flush();

        List<UUID> safeIds = categoryIds == null ? List.of() : categoryIds;
        List<Map<String, Object>> updated = saveCategoryLinks(supplierId, safeIds);

        auditService.record(
                new AuditEvent.Builder(AuditAction.SUPPLIER_CATEGORIES_CHANGED, "suppliers")
                        .entityId(supplierId)
                        .actor(context.getUserId(), context.getUsername())
                        .changed("categoryIds", oldIds, safeIds)
                        .build());
        return updated;
    }

    /** Lists all product-variant links for one supplier. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSupplierProducts(AccessContext context, UUID supplierId) {
        context.requireAnyGlobal(
                Permission.SUPPLIER_VIEW, Permission.PO_CREATE, Permission.PO_APPROVE);
        requireSupplier(supplierId);
        List<SupplierVariant> links =
                supplierVariantRepository.findBySupplierIdOrderByUpdatedAtDesc(supplierId);
        if (links.isEmpty()) {
            return List.of();
        }
        List<UUID> variantIds = links.stream().map(SupplierVariant::getVariantId).toList();
        Map<UUID, ProductVariant> variants = new LinkedHashMap<>();
        for (ProductVariant v : variantRepository.findByIdIn(variantIds)) {
            variants.put(v.getId(), v);
        }
        Set<UUID> productIds = new LinkedHashSet<>();
        for (ProductVariant v : variants.values()) {
            productIds.add(v.getProductId());
        }
        Map<UUID, Product> products = new LinkedHashMap<>();
        for (Product p : productRepository.findAllById(productIds)) {
            products.put(p.getId(), p);
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        List<Map<String, Object>> rows = new ArrayList<>(links.size());
        for (SupplierVariant link : links) {
            ProductVariant variant = variants.get(link.getVariantId());
            Product product = variant == null ? null : products.get(variant.getProductId());
            rows.add(toSupplierVariantDto(link, variant, product, canSeeMoney));
        }
        return rows;
    }

    /**
     * Searches active variants orderable from a supplier (linked variants plus variants previously
     * received from that supplier, or the entire active catalog when {@code includeAll} is true),
     * respecting procurement money visibility.
     */
    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> listOrderableVariants(
            AccessContext context,
            UUID supplierId,
            String q,
            boolean includeAll,
            Pageable pageable) {
        context.requireAnyGlobal(
                Permission.SUPPLIER_VIEW, Permission.PO_CREATE, Permission.PO_APPROVE);
        requireSupplier(supplierId);

        List<SupplierVariant> links =
                supplierVariantRepository.findBySupplierIdOrderByUpdatedAtDesc(supplierId);
        Map<UUID, SupplierVariant> linksByVariant = new LinkedHashMap<>();
        for (SupplierVariant link : links) {
            linksByVariant.put(link.getVariantId(), link);
        }
        Set<UUID> receivedVariantIds =
                new LinkedHashSet<>(
                        goodsReceiptLineRepository.findDistinctVariantIdsBySupplierId(supplierId));

        Set<UUID> suppliedVariantIds = new LinkedHashSet<>(linksByVariant.keySet());
        suppliedVariantIds.addAll(receivedVariantIds);

        if (!includeAll && suppliedVariantIds.isEmpty()) {
            return PageResponse.of(Page.empty(pageable));
        }

        String search = q == null || q.isBlank() ? null : q.trim();
        Page<ProductVariant> pageResult =
                includeAll
                        ? variantRepository.search(search, true, pageable)
                        : variantRepository.searchOrderableSubset(
                                suppliedVariantIds, search, pageable);
        List<ProductVariant> variants = pageResult.getContent();
        if (variants.isEmpty()) {
            return PageResponse.of(
                    new PageImpl<>(
                            List.of(), pageResult.getPageable(), pageResult.getTotalElements()));
        }

        Set<UUID> productIds = new LinkedHashSet<>();
        for (ProductVariant v : variants) {
            productIds.add(v.getProductId());
        }
        Map<UUID, Product> productsById = new LinkedHashMap<>();
        for (Product p : productRepository.findAllById(productIds)) {
            productsById.put(p.getId(), p);
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        List<Map<String, Object>> items = new ArrayList<>(variants.size());
        for (ProductVariant variant : variants) {
            Product product = productsById.get(variant.getProductId());
            SupplierVariant link = linksByVariant.get(variant.getId());
            boolean supplied = suppliedVariantIds.contains(variant.getId());
            String primaryBarcode =
                    barcodeRepository
                            .findFirstByVariantIdAndKind(
                                    variant.getId(), VariantBarcode.Kind.PRIMARY)
                            .map(VariantBarcode::getBarcode)
                            .orElse(null);

            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("id", variant.getId());
            dto.put("productId", variant.getProductId());
            dto.put("productCode", product != null ? product.getProductCode() : null);
            dto.put("productName", product != null ? product.getName() : null);
            dto.put("sku", variant.getSku());
            dto.put("color", variant.getColor());
            dto.put("size", variant.getSize());
            dto.put("otherAttribute", variant.getOtherAttribute());
            dto.put("primaryBarcode", primaryBarcode);
            dto.put("sellingPrice", variant.getSellingPrice());
            dto.put("isActive", variant.isActive());
            dto.put("suppliedBySupplier", supplied);
            dto.put("isLinked", link != null);
            dto.put("isPreferred", link != null && link.isPreferred());
            if (canSeeMoney) {
                dto.put(
                        "costPrice",
                        costHistoryRepository
                                .findLatest(variant.getId())
                                .map(VariantCostHistory::getValue)
                                .orElse(null));
                dto.put("agreedUnitCost", link != null ? link.getAgreedUnitCost() : null);
                BigDecimal lastUnitCost = null;
                if (receivedVariantIds.contains(variant.getId())) {
                    List<GoodsReceiptLine> prior =
                            goodsReceiptLineRepository.findByVariantAndSupplierOrderedDesc(
                                    variant.getId(), supplierId);
                    if (!prior.isEmpty()) {
                        lastUnitCost = prior.get(0).getUnitCost();
                    }
                }
                dto.put("lastUnitCost", lastUnitCost);
            }
            items.add(dto);
        }

        return PageResponse.of(
                new PageImpl<>(items, pageResult.getPageable(), pageResult.getTotalElements()));
    }

    /**
     * Creates or updates a supplier-variant link, enforcing money visibility and preferred
     * uniqueness.
     */
    @Transactional
    public Map<String, Object> upsertSupplierProduct(
            AccessContext context, UUID supplierId, UUID variantId, UpsertLinkInput input) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        requireSupplier(supplierId);
        // Lock the variant row so concurrent preferred-supplier updates serialize cleanly.
        ProductVariant variant =
                variantRepository
                        .findByIdForUpdate(variantId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        Product product =
                productRepository
                        .findById(variant.getProductId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        if (!canSeeMoney && input.agreedUnitCost() != null) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to view or set agreed purchase prices.");
        }
        if (input.agreedUnitCost() != null && input.agreedUnitCost().signum() < 0) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Agreed unit cost must not be negative.");
        }
        if (input.leadTimeDays() != null
                && (input.leadTimeDays() < 0 || input.leadTimeDays() > 365)) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Lead time days must be between 0 and 365.");
        }
        SupplierPaymentRules.rejectCardNumberInText(input.supplierSku());

        Instant now = Instant.now(clock);
        String supplierSku = ProcurementFormatting.trimToNull(input.supplierSku());
        boolean preferred = Boolean.TRUE.equals(input.preferred());

        if (preferred) {
            supplierVariantRepository.clearOtherPreferred(variantId, supplierId);
        }

        SupplierVariant link =
                supplierVariantRepository
                        .findBySupplierIdAndVariantId(supplierId, variantId)
                        .orElse(null);

        BigDecimal effectiveCost;
        if (canSeeMoney) {
            effectiveCost =
                    input.agreedUnitCost() == null
                            ? null
                            : Money.of(input.agreedUnitCost()).amount();
        } else {
            effectiveCost = link == null ? null : link.getAgreedUnitCost();
        }

        if (link == null) {
            link =
                    new SupplierVariant(
                            UUID.randomUUID(),
                            supplierId,
                            variantId,
                            supplierSku,
                            effectiveCost,
                            input.leadTimeDays(),
                            preferred,
                            now);
        } else {
            link.update(supplierSku, effectiveCost, input.leadTimeDays(), preferred, now);
        }
        supplierVariantRepository.saveAndFlush(link);

        AuditEvent.Builder audit =
                new AuditEvent.Builder(
                                AuditAction.SUPPLIER_PRODUCT_LINK_CHANGED, "supplier_variants")
                        .entityId(link.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("supplierId", supplierId)
                        .added("variantId", variantId)
                        .added("supplierSku", supplierSku)
                        .added("leadTimeDays", input.leadTimeDays())
                        .added("isPreferred", preferred);
        if (canSeeMoney) {
            audit.added("agreedUnitCost", effectiveCost);
        }
        auditService.record(audit.build());

        return toSupplierVariantDto(link, variant, product, canSeeMoney);
    }

    /** Removes a supplier-variant link. */
    @Transactional
    public void removeSupplierProduct(AccessContext context, UUID supplierId, UUID variantId) {
        context.requireGlobal(Permission.SUPPLIER_MANAGE);
        requireSupplier(supplierId);
        SupplierVariant existing =
                supplierVariantRepository
                        .findBySupplierIdAndVariantId(supplierId, variantId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        supplierVariantRepository.deleteById(existing.getId());

        auditService.record(
                new AuditEvent.Builder(
                                AuditAction.SUPPLIER_PRODUCT_LINK_CHANGED, "supplier_variants")
                        .entityId(existing.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("supplierId", supplierId)
                        .added("variantId", variantId)
                        .added("removed", true)
                        .build());
    }

    /**
     * Builds a free-line WhatsApp / call restock inquiry message for a supplier without creating a
     * PO.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> buildRestockMessage(
            AccessContext context, UUID supplierId, RestockMessageInput input) {
        if (!context.can(Permission.SUPPLIER_VIEW) && !context.can(Permission.PO_CREATE)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to build a supplier restock message.");
        }
        Supplier supplier = requireSupplier(supplierId);
        if (input.lines() == null || input.lines().isEmpty()) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_EMPTY,
                    422,
                    "At least one variant line is required to build a message.");
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        boolean includePrices = Boolean.TRUE.equals(input.includePrices()) && canSeeMoney;

        List<PurchaseMessageBuilder.MessageLine> messageLines =
                new ArrayList<>(input.lines().size());
        for (RestockMessageLineInput line : input.lines()) {
            if (line.variantId() == null) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Variant id is required on each line.");
            }
            if (line.quantity() <= 0) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Line quantity must be positive.");
            }
            ProductVariant variant =
                    variantRepository
                            .findById(line.variantId())
                            .orElseThrow(
                                    () ->
                                            new NotFoundException(
                                                    "The requested record was not found."));
            Product product =
                    productRepository
                            .findById(variant.getProductId())
                            .orElseThrow(
                                    () ->
                                            new NotFoundException(
                                                    "The requested record was not found."));

            BigDecimal unitCost = null;
            if (includePrices) {
                unitCost =
                        line.unitCost() != null
                                ? Money.of(line.unitCost()).amount()
                                : suggestUnitCost(supplierId, variant.getId());
            }

            messageLines.add(
                    new PurchaseMessageBuilder.MessageLine(
                            product.getName(),
                            ProcurementFormatting.variantLabel(
                                    variant.getColor(),
                                    variant.getSize(),
                                    variant.getOtherAttribute()),
                            variant.getSku(),
                            line.quantity(),
                            unitCost));
        }

        ContactLinks baseLinks =
                ContactLinks.build(supplier.getPhone(), supplier.getWhatsappNumber());
        String businessName = settingService.get(SettingKey.BUSINESS_NAME, String.class);
        PurchaseMessageBuilder.BuiltMessage built =
                PurchaseMessageBuilder.build(
                        supplier.getContactName(),
                        businessName,
                        null,
                        messageLines,
                        includePrices,
                        baseLinks.whatsappDigits());
        ContactLinks withText =
                ContactLinks.build(supplier.getPhone(), supplier.getWhatsappNumber(), built.text());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", built.text());
        body.put("whatsappUrl", withText.whatsappUrl());
        body.put("callUrl", withText.callUrl());
        body.put("hasWhatsapp", withText.hasWhatsapp());
        body.put("truncated", built.truncated());
        return body;
    }

    /**
     * Resolves suggested prefill unit cost for a supplier + variant: agreed link cost, else last
     * purchase cost from this supplier, else variant's current cost, else {@code null}.
     */
    BigDecimal suggestUnitCost(UUID supplierId, UUID variantId) {
        Optional<SupplierVariant> link =
                supplierVariantRepository.findBySupplierIdAndVariantId(supplierId, variantId);
        if (link.isPresent() && link.get().getAgreedUnitCost() != null) {
            return link.get().getAgreedUnitCost();
        }
        List<GoodsReceiptLine> priorFromSupplier =
                goodsReceiptLineRepository.findByVariantAndSupplierOrderedDesc(
                        variantId, supplierId);
        if (!priorFromSupplier.isEmpty()) {
            return priorFromSupplier.get(0).getUnitCost();
        }
        return costHistoryRepository
                .findLatest(variantId)
                .map(VariantCostHistory::getValue)
                .orElse(null);
    }

    Supplier requireSupplier(UUID id) {
        return supplierRepository
                .findById(id)
                .orElseThrow(() -> new NotFoundException("The requested record was not found."));
    }

    SupplierBalance computeBalance(UUID supplierId) {
        List<SupplierLedgerEntry> entries =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        List<SupplierBalance.Entry> domainEntries = new ArrayList<>(entries.size());
        for (SupplierLedgerEntry entry : entries) {
            domainEntries.add(new SupplierBalance.Entry(entry.getEntryType(), entry.getAmount()));
        }
        return SupplierBalance.fromEntries(domainEntries);
    }

    private Map<UUID, SupplierBalance> loadBalances(List<UUID> supplierIds) {
        Map<UUID, List<SupplierBalance.Entry>> grouped = new LinkedHashMap<>();
        for (SupplierLedgerEntry entry : ledgerEntryRepository.findBySupplierIdIn(supplierIds)) {
            grouped.computeIfAbsent(entry.getSupplierId(), k -> new ArrayList<>())
                    .add(new SupplierBalance.Entry(entry.getEntryType(), entry.getAmount()));
        }
        Map<UUID, SupplierBalance> result = new LinkedHashMap<>();
        for (UUID supplierId : supplierIds) {
            result.put(
                    supplierId,
                    SupplierBalance.fromEntries(grouped.getOrDefault(supplierId, List.of())));
        }
        return result;
    }

    private Map<UUID, List<Map<String, Object>>> loadCategoriesBySupplier(List<UUID> supplierIds) {
        List<SupplierCategory> links = supplierCategoryRepository.findBySupplierIdIn(supplierIds);
        if (links.isEmpty()) {
            return Map.of();
        }
        Set<UUID> catIds = new LinkedHashSet<>();
        for (SupplierCategory link : links) {
            catIds.add(link.getCategoryId());
        }
        Map<UUID, Category> categories = new LinkedHashMap<>();
        for (Category c : categoryRepository.findAllById(catIds)) {
            categories.put(c.getId(), c);
        }
        Map<UUID, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (SupplierCategory link : links) {
            Category cat = categories.get(link.getCategoryId());
            if (cat != null) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", cat.getId());
                item.put("name", cat.getName());
                grouped.computeIfAbsent(link.getSupplierId(), k -> new ArrayList<>()).add(item);
            }
        }
        return grouped;
    }

    private List<Map<String, Object>> saveCategoryLinks(UUID supplierId, List<UUID> categoryIds) {
        Set<UUID> distinctIds = new LinkedHashSet<>(categoryIds);
        List<Map<String, Object>> result = new ArrayList<>(distinctIds.size());
        for (UUID categoryId : distinctIds) {
            Category category =
                    categoryRepository
                            .findById(categoryId)
                            .orElseThrow(
                                    () ->
                                            new NotFoundException(
                                                    "The requested record was not found."));
            supplierCategoryRepository.save(new SupplierCategory(supplierId, categoryId));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", category.getId());
            item.put("name", category.getName());
            result.add(item);
        }
        return result;
    }

    private static boolean matchesQuery(Supplier supplier, String needle) {
        return containsIgnoreCase(supplier.getName(), needle)
                || containsIgnoreCase(supplier.getBusinessName(), needle)
                || containsIgnoreCase(supplier.getContactName(), needle)
                || containsIgnoreCase(supplier.getEmail(), needle);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static String requireValidName(String rawName) {
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Supplier name is required.");
        }
        if (trimmed.length() > 160) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Supplier name must be at most 160 characters.");
        }
        return trimmed;
    }

    private static void validateTerms(Integer paymentTermsDays) {
        if (paymentTermsDays != null && (paymentTermsDays < 0 || paymentTermsDays > 365)) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Payment terms must be between 0 and 365 days.");
        }
    }

    private Map<String, Object> toSupplierDto(
            Supplier supplier,
            List<Map<String, Object>> categories,
            SupplierBalance balance,
            boolean includeLedger,
            Integer productCount) {
        ContactLinks links = ContactLinks.build(supplier.getPhone(), supplier.getWhatsappNumber());
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", supplier.getId());
        dto.put("name", supplier.getName());
        dto.put("businessName", supplier.getBusinessName());
        dto.put("contactName", supplier.getContactName());
        dto.put("phone", supplier.getPhone());
        dto.put("whatsappNumber", supplier.getWhatsappNumber());
        dto.put("email", supplier.getEmail());
        dto.put("address", supplier.getAddress());
        dto.put("notes", supplier.getNotes());
        dto.put("paymentTermsDays", supplier.getPaymentTermsDays());
        dto.put("isActive", supplier.isActive());
        dto.put("callUrl", links.callUrl());
        dto.put("whatsappUrl", links.whatsappUrl());
        dto.put("hasWhatsapp", links.hasWhatsapp());
        dto.put("categories", categories);
        if (productCount != null) {
            dto.put("productCount", productCount);
        }
        if (includeLedger && balance != null) {
            dto.put("balance", balance.netBalance().amount());
            dto.put("payable", balance.payable().amount());
            dto.put("advance", balance.advance().amount());
        }
        dto.put("createdAt", supplier.getCreatedAt());
        dto.put("updatedAt", supplier.getUpdatedAt());
        return dto;
    }

    private Map<String, Object> toSupplierVariantDto(
            SupplierVariant link, ProductVariant variant, Product product, boolean canSeeMoney) {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", link.getId());
        dto.put("supplierId", link.getSupplierId());
        dto.put("variantId", link.getVariantId());
        if (variant != null) {
            dto.put("productId", variant.getProductId());
            dto.put("variantSku", variant.getSku());
            dto.put("color", variant.getColor());
            dto.put("size", variant.getSize());
            dto.put("otherAttribute", variant.getOtherAttribute());
            dto.put(
                    "variantLabel",
                    ProcurementFormatting.variantLabel(
                            variant.getColor(), variant.getSize(), variant.getOtherAttribute()));
            dto.put("variantActive", variant.isActive());
        }
        if (product != null) {
            dto.put("productCode", product.getProductCode());
            dto.put("productName", product.getName());
        }
        dto.put("supplierSku", link.getSupplierSku());
        if (canSeeMoney) {
            dto.put("agreedUnitCost", link.getAgreedUnitCost());
        }
        dto.put("leadTimeDays", link.getLeadTimeDays());
        dto.put("isPreferred", link.isPreferred());
        dto.put("updatedAt", link.getUpdatedAt());
        return dto;
    }

    /** Input record for creating or updating a supplier. */
    public record SaveSupplierInput(
            String name,
            String businessName,
            String contactName,
            String phone,
            String whatsappNumber,
            String email,
            String address,
            String notes,
            Integer paymentTermsDays,
            List<UUID> categoryIds,
            String demoKey) {}

    /** Input record for upserting a supplier-variant link. */
    public record UpsertLinkInput(
            String supplierSku,
            BigDecimal agreedUnitCost,
            Integer leadTimeDays,
            Boolean preferred) {}

    /** Input record for a free-line restock message request. */
    public record RestockMessageInput(List<RestockMessageLineInput> lines, Boolean includePrices) {}

    /** Single variant line in a restock message request. */
    public record RestockMessageLineInput(UUID variantId, int quantity, BigDecimal unitCost) {}
}
