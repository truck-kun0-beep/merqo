package com.merqo.procurement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.web.PageResponse;
import com.merqo.inventory.InventoryPolicy;
import com.merqo.inventory.InventoryPolicyRepository;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockBalanceRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.ContactLinks;
import com.merqo.procurement.domain.PriceChange;
import com.merqo.procurement.domain.ProcurementVisibility;
import com.merqo.procurement.domain.PurchaseHistoryStats;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.domain.ReceiptValuation;
import com.merqo.procurement.domain.RestockSuggester;
import com.merqo.procurement.domain.SupplierPriceRisePolicy;
import com.merqo.procurement.persistence.GoodsReceipt;
import com.merqo.procurement.persistence.GoodsReceiptLine;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.GoodsReceiptRepository;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.procurement.persistence.SupplierVariant;
import com.merqo.procurement.persistence.SupplierVariantRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/**
 * Application service for product-to-supplier search, purchase price history and trends,
 * deterministic restock suggestions, and procurement summary counts.
 *
 * <p>Responsibility: answer "who supplies this product and at what price?", compute derived
 * historical purchase statistics and trends, generate location-scoped restock suggestions via
 * {@link RestockSuggester}, and strictly enforce {@link ProcurementVisibility} on all monetary
 * fields.
 *
 * <p>OOP concept: <b>Query Facade &amp; Analytics Delegation</b> — aggregates read-only persistence
 * projections through pure Java calculators ({@link PurchaseHistoryStats}, {@link PriceChange},
 * {@link SupplierPriceRisePolicy}, {@link RestockSuggester}) without storing derived values.
 */
@Service
public class ProcurementSearchService {

    private static final int MAX_SEARCH_VARIANTS = 20;
    private static final int MAX_TREND_POINTS = 50;

    private static final Set<PurchaseOrderStatus> ON_ORDER_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private static final Set<PurchaseOrderStatus> RECEIVABLE_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final VariantCostHistoryRepository costHistoryRepository;
    private final SupplierRepository supplierRepository;
    private final SupplierVariantRepository supplierVariantRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository poLineRepository;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final StockBalanceRepository stockBalanceRepository;
    private final InventoryPolicyRepository inventoryPolicyRepository;
    private final LocationRepository locationRepository;
    private final SupplierLedgerService ledgerService;
    private final SettingService settingService;
    private final Clock clock;

    public ProcurementSearchService(
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            VariantCostHistoryRepository costHistoryRepository,
            SupplierRepository supplierRepository,
            SupplierVariantRepository supplierVariantRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository poLineRepository,
            GoodsReceiptRepository goodsReceiptRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            StockBalanceRepository stockBalanceRepository,
            InventoryPolicyRepository inventoryPolicyRepository,
            LocationRepository locationRepository,
            SupplierLedgerService ledgerService,
            SettingService settingService,
            Clock clock) {
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.costHistoryRepository = costHistoryRepository;
        this.supplierRepository = supplierRepository;
        this.supplierVariantRepository = supplierVariantRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.poLineRepository = poLineRepository;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.stockBalanceRepository = stockBalanceRepository;
        this.inventoryPolicyRepository = inventoryPolicyRepository;
        this.locationRepository = locationRepository;
        this.ledgerService = ledgerService;
        this.settingService = settingService;
        this.clock = clock;
    }

    /**
     * Searches up to 20 variants by product code, product name, SKU, or exact barcode and returns
     * every linked or historical supplier with derived price/quantity statistics.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> searchByProduct(AccessContext context, String q) {
        context.requireGlobal(Permission.SUPPLIER_VIEW);
        String trimmed = q == null ? "" : q.trim();
        if (trimmed.length() < 2) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Search query must be at least 2 characters.");
        }

        List<ProductVariant> variants =
                variantRepository.searchForSupplierLookup(
                        trimmed, trimmed, PageRequest.of(0, MAX_SEARCH_VARIANTS));
        if (variants.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("query", trimmed);
            empty.put("variants", List.of());
            return empty;
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        BigDecimal riseThreshold =
                settingService.get(
                        SettingKey.THRESHOLD_SUPPLIER_PRICE_RISE_PERCENT, BigDecimal.class);

        Set<UUID> productIds = new LinkedHashSet<>();
        List<UUID> variantIds = new ArrayList<>(variants.size());
        for (ProductVariant v : variants) {
            productIds.add(v.getProductId());
            variantIds.add(v.getId());
        }
        Map<UUID, Product> products = new LinkedHashMap<>();
        for (Product p : productRepository.findAllById(productIds)) {
            products.put(p.getId(), p);
        }

        Map<UUID, Map<UUID, SupplierVariant>> linksByVariantAndSupplier = new LinkedHashMap<>();
        Set<UUID> allSupplierIds = new LinkedHashSet<>();
        for (SupplierVariant sv : supplierVariantRepository.findByVariantIdIn(variantIds)) {
            linksByVariantAndSupplier
                    .computeIfAbsent(sv.getVariantId(), k -> new LinkedHashMap<>())
                    .put(sv.getSupplierId(), sv);
            allSupplierIds.add(sv.getSupplierId());
        }

        // Load all goods receipt lines for the matched variants.
        Map<UUID, Map<UUID, List<ReceiptObservation>>> obsByVariantAndSupplier =
                new LinkedHashMap<>();
        Map<UUID, GoodsReceipt> receiptCache = new LinkedHashMap<>();
        for (UUID variantId : variantIds) {
            List<GoodsReceiptLine> lines =
                    goodsReceiptLineRepository.findByVariantIdOrderedDesc(variantId);
            if (lines.isEmpty()) {
                continue;
            }
            Set<UUID> missingReceiptIds = new LinkedHashSet<>();
            for (GoodsReceiptLine line : lines) {
                if (!receiptCache.containsKey(line.getGoodsReceiptId())) {
                    missingReceiptIds.add(line.getGoodsReceiptId());
                }
            }
            if (!missingReceiptIds.isEmpty()) {
                for (GoodsReceipt gr : goodsReceiptRepository.findAllById(missingReceiptIds)) {
                    receiptCache.put(gr.getId(), gr);
                    allSupplierIds.add(gr.getSupplierId());
                }
            }
            for (GoodsReceiptLine line : lines) {
                GoodsReceipt gr = receiptCache.get(line.getGoodsReceiptId());
                if (gr == null) {
                    continue;
                }
                obsByVariantAndSupplier
                        .computeIfAbsent(variantId, k -> new LinkedHashMap<>())
                        .computeIfAbsent(gr.getSupplierId(), k -> new ArrayList<>())
                        .add(new ReceiptObservation(gr, line));
            }
        }

        Map<UUID, Supplier> suppliers = new LinkedHashMap<>();
        if (!allSupplierIds.isEmpty()) {
            for (Supplier s : supplierRepository.findAllById(allSupplierIds)) {
                suppliers.put(s.getId(), s);
            }
        }

        List<Map<String, Object>> variantDtos = new ArrayList<>(variants.size());
        for (ProductVariant v : variants) {
            Product product = products.get(v.getProductId());
            Map<UUID, SupplierVariant> links =
                    linksByVariantAndSupplier.getOrDefault(v.getId(), Map.of());
            Map<UUID, List<ReceiptObservation>> obsBySup =
                    obsByVariantAndSupplier.getOrDefault(v.getId(), Map.of());

            Set<UUID> supplierIdsForVariant = new LinkedHashSet<>();
            supplierIdsForVariant.addAll(links.keySet());
            supplierIdsForVariant.addAll(obsBySup.keySet());

            List<SupplierComparisonEntry> entries = new ArrayList<>(supplierIdsForVariant.size());
            for (UUID supId : supplierIdsForVariant) {
                Supplier supplier = suppliers.get(supId);
                if (supplier == null) {
                    continue;
                }
                SupplierVariant link = links.get(supId);
                List<ReceiptObservation> observations =
                        new ArrayList<>(obsBySup.getOrDefault(supId, List.of()));
                // Chronological ascending order for stats & last-vs-previous price change.
                observations.sort(
                        Comparator.comparing((ReceiptObservation o) -> o.receipt().getReceivedAt())
                                .thenComparing(o -> o.receipt().getReceiptNumber()));
                entries.add(
                        buildSupplierComparisonEntry(
                                supplier, link, observations, riseThreshold, canSeeMoney));
            }

            entries.sort(
                    Comparator.comparing(
                                    (SupplierComparisonEntry e) -> e.lastPurchasedAt(),
                                    Comparator.nullsLast(Comparator.reverseOrder()))
                            .thenComparing(
                                    SupplierComparisonEntry::preferred, Comparator.reverseOrder())
                            .thenComparing(e -> e.supplierName().toLowerCase(Locale.ROOT)));

            List<Map<String, Object>> supplierDtos =
                    entries.stream().map(SupplierComparisonEntry::dto).toList();

            Map<String, Object> vDto = new LinkedHashMap<>();
            vDto.put("variantId", v.getId());
            vDto.put("productId", v.getProductId());
            vDto.put("productCode", product != null ? product.getProductCode() : null);
            vDto.put("productName", product != null ? product.getName() : null);
            vDto.put("sku", v.getSku());
            vDto.put("variantActive", v.isActive() && (product == null || product.isActive()));
            vDto.put(
                    "variantLabel",
                    ProcurementFormatting.variantLabel(
                            v.getColor(), v.getSize(), v.getOtherAttribute()));
            vDto.put("suppliers", supplierDtos);
            variantDtos.add(vDto);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("query", trimmed);
        result.put("variants", variantDtos);
        return result;
    }

    /** Returns paginated purchase history, derived stats, and trend points for one variant. */
    @Transactional(readOnly = true)
    public Map<String, Object> getVariantPurchaseHistory(
            AccessContext context,
            UUID variantId,
            UUID supplierId,
            LocalDate fromDate,
            LocalDate toDate,
            Pageable pageable) {
        context.requireGlobal(Permission.SUPPLIER_VIEW);
        ProductVariant variant =
                variantRepository
                        .findById(variantId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        Product product = productRepository.findById(variant.getProductId()).orElse(null);

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        BigDecimal riseThreshold =
                settingService.get(
                        SettingKey.THRESHOLD_SUPPLIER_PRICE_RISE_PERCENT, BigDecimal.class);

        List<GoodsReceiptLine> rawLines =
                goodsReceiptLineRepository.findByVariantIdOrderedDesc(variantId);

        List<HistoryRow> enrichedChronological = enrichChronologicalRows(rawLines, riseThreshold);

        List<HistoryRow> filteredChronological = new ArrayList<>();
        for (HistoryRow row : enrichedChronological) {
            if (supplierId != null && !row.supplierId().equals(supplierId)) {
                continue;
            }
            if (fromDate != null && row.purchaseDate().isBefore(fromDate)) {
                continue;
            }
            if (toDate != null && row.purchaseDate().isAfter(toDate)) {
                continue;
            }
            filteredChronological.add(row);
        }

        Map<String, Object> result =
                buildHistoryResponse(filteredChronological, pageable, canSeeMoney, false);
        result.put("variantId", variant.getId());
        result.put("productId", variant.getProductId());
        result.put("productCode", product != null ? product.getProductCode() : null);
        result.put("productName", product != null ? product.getName() : null);
        result.put("sku", variant.getSku());
        result.put(
                "variantLabel",
                ProcurementFormatting.variantLabel(
                        variant.getColor(), variant.getSize(), variant.getOtherAttribute()));
        return result;
    }

    /** Returns paginated purchase history across all variants for one supplier. */
    @Transactional(readOnly = true)
    public Map<String, Object> getSupplierPurchaseHistory(
            AccessContext context,
            UUID supplierId,
            String q,
            LocalDate fromDate,
            LocalDate toDate,
            Pageable pageable) {
        context.requireGlobal(Permission.SUPPLIER_VIEW);
        Supplier supplier =
                supplierRepository
                        .findById(supplierId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        BigDecimal riseThreshold =
                settingService.get(
                        SettingKey.THRESHOLD_SUPPLIER_PRICE_RISE_PERCENT, BigDecimal.class);

        List<GoodsReceipt> supplierReceipts =
                goodsReceiptRepository.findBySupplierIdOrderByReceivedAtDesc(supplierId);
        List<GoodsReceiptLine> rawLines =
                supplierReceipts.isEmpty()
                        ? List.of()
                        : goodsReceiptLineRepository.findByGoodsReceiptIdIn(
                                supplierReceipts.stream().map(GoodsReceipt::getId).toList());

        // Group by variantId so price change% is always against the previous purchase of the SAME
        // variant from this supplier.
        Map<UUID, List<GoodsReceiptLine>> byVariant = new LinkedHashMap<>();
        for (GoodsReceiptLine line : rawLines) {
            byVariant.computeIfAbsent(line.getVariantId(), k -> new ArrayList<>()).add(line);
        }

        List<HistoryRow> allRows = new ArrayList<>();
        for (List<GoodsReceiptLine> variantLines : byVariant.values()) {
            allRows.addAll(enrichChronologicalRows(variantLines, riseThreshold));
        }
        allRows.sort(
                Comparator.comparing(HistoryRow::receivedAt)
                        .thenComparing(HistoryRow::receiptNumber));

        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        Map<UUID, String> productCodes = new LinkedHashMap<>();
        if (!needle.isEmpty() && !allRows.isEmpty()) {
            Set<UUID> variantIds = new LinkedHashSet<>();
            allRows.forEach(r -> variantIds.add(r.variantId()));
            Map<UUID, ProductVariant> variants = new LinkedHashMap<>();
            for (ProductVariant v : variantRepository.findByIdIn(new ArrayList<>(variantIds))) {
                variants.put(v.getId(), v);
            }
            Set<UUID> pIds = new LinkedHashSet<>();
            variants.values().forEach(v -> pIds.add(v.getProductId()));
            Map<UUID, Product> products = new LinkedHashMap<>();
            for (Product p : productRepository.findAllById(pIds)) {
                products.put(p.getId(), p);
            }
            for (ProductVariant v : variants.values()) {
                Product p = products.get(v.getProductId());
                if (p != null) {
                    productCodes.put(v.getId(), p.getProductCode());
                }
            }
        }

        List<HistoryRow> filteredChronological = new ArrayList<>();
        for (HistoryRow row : allRows) {
            if (fromDate != null && row.purchaseDate().isBefore(fromDate)) {
                continue;
            }
            if (toDate != null && row.purchaseDate().isAfter(toDate)) {
                continue;
            }
            if (!needle.isEmpty() && !matchesSupplierHistoryQuery(row, productCodes, needle)) {
                continue;
            }
            filteredChronological.add(row);
        }

        Map<String, Object> result =
                buildHistoryResponse(filteredChronological, pageable, canSeeMoney, true);
        result.put("supplierId", supplier.getId());
        result.put("supplierName", supplier.getName());
        return result;
    }

    /**
     * Computes deterministic restock suggestions for a location, accounting for on-order quantities
     * and grouped by suggested supplier.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getRestockSuggestions(AccessContext context, UUID locationId) {
        context.requireGlobal(Permission.PO_CREATE);
        if (locationId == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "locationId query parameter is required.");
        }
        Location location =
                locationRepository
                        .findById(locationId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        context.requireInScope(locationId);
        context.require(Permission.INVENTORY_VIEW, locationId);

        int defaultReorderPoint =
                settingService.get(SettingKey.INVENTORY_DEFAULT_REORDER_POINT, Integer.class);
        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);

        List<ProductVariant> activeVariants = variantRepository.findAllActiveWithActiveProduct();
        if (activeVariants.isEmpty()) {
            return emptyRestockResponse(location, defaultReorderPoint);
        }

        Set<UUID> productIds = new LinkedHashSet<>();
        List<UUID> variantIds = new ArrayList<>(activeVariants.size());
        for (ProductVariant v : activeVariants) {
            productIds.add(v.getProductId());
            variantIds.add(v.getId());
        }
        Map<UUID, Product> products = new LinkedHashMap<>();
        for (Product p : productRepository.findAllById(productIds)) {
            products.put(p.getId(), p);
        }

        Map<UUID, StockBalance> balancesByVariant = new LinkedHashMap<>();
        for (StockBalance b :
                stockBalanceRepository.findByLocationIdOrderByVariantIdAsc(locationId)) {
            balancesByVariant.put(b.getVariantId(), b);
        }

        Map<UUID, InventoryPolicy> policiesByVariant = new LinkedHashMap<>();
        for (InventoryPolicy p :
                inventoryPolicyRepository.findByLocationIdIn(List.of(locationId))) {
            policiesByVariant.put(p.getVariantId(), p);
        }

        // Compute open on-order quantities at this destination location.
        List<PurchaseOrderLine> openLines =
                poLineRepository.findOpenLinesAtLocation(locationId, ON_ORDER_STATUSES);
        Map<UUID, Integer> onOrderByVariant = new LinkedHashMap<>();
        if (!openLines.isEmpty()) {
            List<UUID> openLineIds = openLines.stream().map(PurchaseOrderLine::getId).toList();
            Map<UUID, Integer> receivedByLine = new LinkedHashMap<>();
            for (GoodsReceiptLine grLine :
                    goodsReceiptLineRepository.findByPurchaseOrderLineIdIn(openLineIds)) {
                receivedByLine.merge(
                        grLine.getPurchaseOrderLineId(), grLine.getQuantity(), Integer::sum);
            }
            for (PurchaseOrderLine line : openLines) {
                int outstanding =
                        Math.max(
                                0,
                                line.getQuantityOrdered()
                                        - receivedByLine.getOrDefault(line.getId(), 0));
                if (outstanding > 0) {
                    onOrderByVariant.merge(line.getVariantId(), outstanding, Integer::sum);
                }
            }
        }

        // Resolve suggested suppliers (preferred active link, else most recent active supplier who
        // delivered).
        Map<UUID, SupplierVariant> preferredLinkByVariant = new LinkedHashMap<>();
        Set<UUID> candidateSupplierIds = new LinkedHashSet<>();
        for (SupplierVariant sv : supplierVariantRepository.findByVariantIdIn(variantIds)) {
            if (sv.isPreferred()) {
                preferredLinkByVariant.put(sv.getVariantId(), sv);
                candidateSupplierIds.add(sv.getSupplierId());
            }
        }

        Map<UUID, Supplier> allSuppliers = new LinkedHashMap<>();
        for (Supplier s : supplierRepository.findAllOrderedByName()) {
            allSuppliers.put(s.getId(), s);
        }

        // Cache receipts to look up last delivery per variant.
        Map<UUID, GoodsReceipt> receiptCache = new LinkedHashMap<>();

        Map<UUID, List<Map<String, Object>>> groupedBySupplier = new LinkedHashMap<>();
        List<Map<String, Object>> unassignedItems = new ArrayList<>();
        int totalItems = 0;

        for (ProductVariant v : activeVariants) {
            StockBalance balance = balancesByVariant.get(v.getId());
            int available = balance == null ? 0 : balance.getAvailable();
            int onOrder = onOrderByVariant.getOrDefault(v.getId(), 0);
            InventoryPolicy policy = policiesByVariant.get(v.getId());
            Integer policyReorder = policy == null ? null : policy.getReorderPoint();
            Integer policyTarget = policy == null ? null : policy.getTargetStock();

            RestockSuggester.Suggestion suggestion =
                    RestockSuggester.evaluate(
                            available, onOrder, policyReorder, policyTarget, defaultReorderPoint);
            if (!suggestion.needsRestock()) {
                continue;
            }

            totalItems++;
            Product product = products.get(v.getProductId());

            Supplier suggestedSupplier = null;
            BigDecimal suggestedUnitCost = null;

            SupplierVariant preferredLink = preferredLinkByVariant.get(v.getId());
            if (preferredLink != null) {
                Supplier candidate = allSuppliers.get(preferredLink.getSupplierId());
                if (candidate != null && candidate.isActive()) {
                    suggestedSupplier = candidate;
                }
            }

            List<GoodsReceiptLine> variantDeliveries =
                    goodsReceiptLineRepository.findByVariantIdOrderedDesc(v.getId());
            if (!variantDeliveries.isEmpty()) {
                Set<UUID> missingReceiptIds = new LinkedHashSet<>();
                for (GoodsReceiptLine grLine : variantDeliveries) {
                    if (!receiptCache.containsKey(grLine.getGoodsReceiptId())) {
                        missingReceiptIds.add(grLine.getGoodsReceiptId());
                    }
                }
                if (!missingReceiptIds.isEmpty()) {
                    for (GoodsReceipt gr : goodsReceiptRepository.findAllById(missingReceiptIds)) {
                        receiptCache.put(gr.getId(), gr);
                    }
                }
            }

            if (suggestedSupplier == null) {
                for (GoodsReceiptLine grLine : variantDeliveries) {
                    GoodsReceipt gr = receiptCache.get(grLine.getGoodsReceiptId());
                    if (gr == null) {
                        continue;
                    }
                    Supplier candidate = allSuppliers.get(gr.getSupplierId());
                    if (candidate != null && candidate.isActive()) {
                        suggestedSupplier = candidate;
                        break;
                    }
                }
            }

            if (canSeeMoney) {
                if (suggestedSupplier != null) {
                    for (GoodsReceiptLine grLine : variantDeliveries) {
                        GoodsReceipt gr = receiptCache.get(grLine.getGoodsReceiptId());
                        if (gr != null && gr.getSupplierId().equals(suggestedSupplier.getId())) {
                            suggestedUnitCost = grLine.getUnitCost();
                            break;
                        }
                    }
                    if (suggestedUnitCost == null
                            && preferredLink != null
                            && preferredLink.getSupplierId().equals(suggestedSupplier.getId())
                            && preferredLink.getAgreedUnitCost() != null) {
                        suggestedUnitCost = preferredLink.getAgreedUnitCost();
                    }
                }
                if (suggestedUnitCost == null) {
                    suggestedUnitCost =
                            costHistoryRepository
                                    .findLatest(v.getId())
                                    .map(VariantCostHistory::getValue)
                                    .orElse(null);
                }
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("variantId", v.getId());
            item.put("productId", v.getProductId());
            item.put("productCode", product != null ? product.getProductCode() : null);
            item.put("productName", product != null ? product.getName() : null);
            item.put("sku", v.getSku());
            item.put(
                    "variantLabel",
                    ProcurementFormatting.variantLabel(
                            v.getColor(), v.getSize(), v.getOtherAttribute()));
            item.put("available", available);
            item.put("onOrder", onOrder);
            item.put("reorderPoint", suggestion.effectiveReorderPoint());
            item.put("targetStock", suggestion.effectiveTarget());
            item.put("suggestedQuantity", suggestion.suggestedQuantity());
            item.put(
                    "suggestedSupplierId",
                    suggestedSupplier == null ? null : suggestedSupplier.getId());
            item.put(
                    "suggestedSupplierName",
                    suggestedSupplier == null ? null : suggestedSupplier.getName());
            item.put("hasSupplier", suggestedSupplier != null);
            if (canSeeMoney) {
                item.put("lastUnitCost", suggestedUnitCost);
            }

            if (suggestedSupplier != null) {
                groupedBySupplier
                        .computeIfAbsent(suggestedSupplier.getId(), k -> new ArrayList<>())
                        .add(item);
            } else {
                unassignedItems.add(item);
            }
        }

        List<Map<String, Object>> groups = new ArrayList<>(groupedBySupplier.size());
        for (Map.Entry<UUID, List<Map<String, Object>>> entry : groupedBySupplier.entrySet()) {
            Supplier sup = allSuppliers.get(entry.getKey());
            Map<String, Object> group = new LinkedHashMap<>();
            group.put("supplierId", entry.getKey());
            group.put("supplierName", sup != null ? sup.getName() : null);
            group.put("items", entry.getValue());
            groups.add(group);
        }
        groups.sort(
                Comparator.comparing(
                        g ->
                                g.get("supplierName") == null
                                        ? ""
                                        : g.get("supplierName")
                                                .toString()
                                                .toLowerCase(Locale.ROOT)));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("locationId", location.getId());
        response.put("locationCode", location.getCode());
        response.put("locationName", location.getName());
        response.put("defaultReorderPoint", defaultReorderPoint);
        response.put("totalItems", totalItems);
        response.put("groups", groups);
        response.put("unassignedItems", unassignedItems);
        return response;
    }

    /** Returns count-only procurement summary figures scoped to caller permissions. */
    @Transactional(readOnly = true)
    public Map<String, Object> getSummary(AccessContext context) {
        boolean canSeePos =
                context.can(Permission.SUPPLIER_VIEW)
                        || context.can(Permission.PO_CREATE)
                        || context.can(Permission.PO_APPROVE);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        boolean canSeeLedger = ProcurementVisibility.canSeeLedger(context);

        if (!canSeePos && !context.isOwner() && receiveLocations.isEmpty() && !canSeeLedger) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to view procurement summary.");
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        if (canSeePos) {
            summary.put("drafts", purchaseOrderRepository.countByStatus(PurchaseOrderStatus.DRAFT));
            summary.put("openOrders", purchaseOrderRepository.countByStatusIn(ON_ORDER_STATUSES));
        }
        if (context.isOwner()) {
            summary.put(
                    "receivableAtMyLocations",
                    purchaseOrderRepository.countByStatusIn(RECEIVABLE_STATUSES));
        } else if (!receiveLocations.isEmpty()) {
            summary.put(
                    "receivableAtMyLocations",
                    purchaseOrderRepository.countByDestinationLocationIdInAndStatusIn(
                            receiveLocations, RECEIVABLE_STATUSES));
        } else if (canSeePos) {
            summary.put("receivableAtMyLocations", 0L);
        }
        if (canSeeLedger) {
            summary.put("suppliersOverdue", ledgerService.countOverdueSuppliers(context));
        }
        return summary;
    }

    private SupplierComparisonEntry buildSupplierComparisonEntry(
            Supplier supplier,
            SupplierVariant link,
            List<ReceiptObservation> chronological,
            BigDecimal riseThreshold,
            boolean canSeeMoney) {
        ContactLinks links = ContactLinks.build(supplier.getPhone(), supplier.getWhatsappNumber());
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("supplierId", supplier.getId());
        dto.put("supplierName", supplier.getName());
        dto.put("isActive", supplier.isActive());
        dto.put("phone", supplier.getPhone());
        dto.put("callUrl", links.callUrl());
        dto.put("whatsappUrl", links.whatsappUrl());
        dto.put("hasWhatsapp", links.hasWhatsapp());
        dto.put("isLinked", link != null);
        dto.put("isPreferred", link != null && link.isPreferred());
        dto.put("supplierSku", link == null ? null : link.getSupplierSku());
        dto.put("leadTimeDays", link == null ? null : link.getLeadTimeDays());

        Instant lastPurchasedAt = null;
        if (chronological.isEmpty()) {
            dto.put("lastPurchaseDate", null);
            dto.put("lastPurchasedAt", null);
            dto.put("lastQuantity", 0);
            dto.put("totalQuantity", 0L);
            dto.put("purchaseCount", 0);
            dto.put("statusLabel", "listed, not yet purchased");
            if (canSeeMoney) {
                dto.put("lastUnitCost", null);
                dto.put("minUnitCost", null);
                dto.put("maxUnitCost", null);
                dto.put("weightedAverageCost", null);
                dto.put("agreedUnitCost", link == null ? null : link.getAgreedUnitCost());
                dto.put("lastPriceChangePercent", null);
                dto.put("priceRiseFlag", false);
            }
        } else {
            List<PurchaseHistoryStats.PurchasePoint> points = new ArrayList<>(chronological.size());
            for (ReceiptObservation obs : chronological) {
                points.add(
                        new PurchaseHistoryStats.PurchasePoint(
                                obs.receipt().getReceivedAt(),
                                supplier.getId(),
                                supplier.getName(),
                                obs.line().getQuantity(),
                                obs.line().getUnitCost()));
            }
            PurchaseHistoryStats.Stats stats = PurchaseHistoryStats.compute(points);
            ReceiptObservation latest = chronological.get(chronological.size() - 1);
            lastPurchasedAt = latest.receipt().getReceivedAt();
            LocalDate lastDateDhaka =
                    lastPurchasedAt.atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();

            dto.put("lastPurchaseDate", lastDateDhaka);
            dto.put("lastPurchasedAt", lastPurchasedAt);
            dto.put("lastQuantity", latest.line().getQuantity());
            dto.put("totalQuantity", stats.totalQuantity());
            dto.put("purchaseCount", stats.purchaseCount());
            dto.put("statusLabel", null);

            if (canSeeMoney) {
                BigDecimal lastChangePercent = null;
                boolean priceRiseFlag = false;
                if (chronological.size() >= 2) {
                    BigDecimal previousCost =
                            chronological.get(chronological.size() - 2).line().getUnitCost();
                    lastChangePercent =
                            PriceChange.percentChange(latest.line().getUnitCost(), previousCost);
                    priceRiseFlag =
                            SupplierPriceRisePolicy.isPriceRise(lastChangePercent, riseThreshold);
                }
                dto.put("lastUnitCost", stats.lastUnitCost().amount());
                dto.put("minUnitCost", stats.minUnitCost().amount());
                dto.put("maxUnitCost", stats.maxUnitCost().amount());
                dto.put("weightedAverageCost", stats.weightedAverageCost().amount());
                dto.put("agreedUnitCost", link == null ? null : link.getAgreedUnitCost());
                dto.put("lastPriceChangePercent", lastChangePercent);
                dto.put("priceRiseFlag", priceRiseFlag);
            }
        }

        return new SupplierComparisonEntry(
                supplier.getName(), link != null && link.isPreferred(), lastPurchasedAt, dto);
    }

    private List<HistoryRow> enrichChronologicalRows(
            List<GoodsReceiptLine> rawLines, BigDecimal riseThreshold) {
        if (rawLines.isEmpty()) {
            return List.of();
        }
        Set<UUID> receiptIds = new LinkedHashSet<>();
        for (GoodsReceiptLine line : rawLines) {
            receiptIds.add(line.getGoodsReceiptId());
        }
        Map<UUID, GoodsReceipt> receipts = new LinkedHashMap<>();
        Set<UUID> supplierIds = new LinkedHashSet<>();
        Set<UUID> poIds = new LinkedHashSet<>();
        for (GoodsReceipt gr : goodsReceiptRepository.findAllById(receiptIds)) {
            receipts.put(gr.getId(), gr);
            supplierIds.add(gr.getSupplierId());
            poIds.add(gr.getPurchaseOrderId());
        }
        Map<UUID, Supplier> suppliers = new LinkedHashMap<>();
        for (Supplier s : supplierRepository.findAllById(supplierIds)) {
            suppliers.put(s.getId(), s);
        }
        Map<UUID, PurchaseOrder> pos = new LinkedHashMap<>();
        for (PurchaseOrder po : purchaseOrderRepository.findAllById(poIds)) {
            pos.put(po.getId(), po);
        }

        List<ReceiptObservation> sorted = new ArrayList<>(rawLines.size());
        for (GoodsReceiptLine line : rawLines) {
            GoodsReceipt gr = receipts.get(line.getGoodsReceiptId());
            if (gr != null) {
                sorted.add(new ReceiptObservation(gr, line));
            }
        }
        sorted.sort(
                Comparator.comparing((ReceiptObservation o) -> o.receipt().getReceivedAt())
                        .thenComparing(o -> o.receipt().getReceiptNumber()));

        Map<UUID, BigDecimal> previousCostBySupplier = new LinkedHashMap<>();
        List<HistoryRow> enriched = new ArrayList<>(sorted.size());
        for (ReceiptObservation obs : sorted) {
            GoodsReceipt gr = obs.receipt();
            GoodsReceiptLine line = obs.line();
            Supplier sup = suppliers.get(gr.getSupplierId());
            PurchaseOrder po = pos.get(gr.getPurchaseOrderId());

            BigDecimal prevCost = previousCostBySupplier.get(gr.getSupplierId());
            BigDecimal changePercent = PriceChange.percentChange(line.getUnitCost(), prevCost);
            boolean riseFlag = SupplierPriceRisePolicy.isPriceRise(changePercent, riseThreshold);
            previousCostBySupplier.put(gr.getSupplierId(), line.getUnitCost());

            LocalDate dhakaDate =
                    gr.getReceivedAt().atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();

            enriched.add(
                    new HistoryRow(
                            line.getId(),
                            gr.getId(),
                            gr.getReceiptNumber(),
                            gr.getPurchaseOrderId(),
                            po != null ? po.getPoNumber() : null,
                            gr.getSupplierId(),
                            sup != null ? sup.getName() : null,
                            line.getVariantId(),
                            line.getProductNameSnapshot(),
                            line.getSkuSnapshot(),
                            line.getBarcodeSnapshot(),
                            ProcurementFormatting.variantLabel(
                                    line.getColorSnapshot(), line.getSizeSnapshot(), null),
                            dhakaDate,
                            gr.getReceivedAt(),
                            line.getQuantity(),
                            line.getUnitCost(),
                            changePercent,
                            riseFlag));
        }
        return enriched;
    }

    private Map<String, Object> buildHistoryResponse(
            List<HistoryRow> filteredChronological,
            Pageable pageable,
            boolean canSeeMoney,
            boolean includeVariantColumns) {
        List<HistoryRow> newestFirst = new ArrayList<>(filteredChronological);
        java.util.Collections.reverse(newestFirst);

        int total = newestFirst.size();
        int start = (int) Math.min(pageable.getOffset(), total);
        int end = Math.min(start + pageable.getPageSize(), total);
        List<HistoryRow> pageRows = newestFirst.subList(start, end);

        List<Map<String, Object>> rowDtos = new ArrayList<>(pageRows.size());
        for (HistoryRow row : pageRows) {
            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("id", row.receiptLineId());
            dto.put("receiptId", row.receiptId());
            dto.put("receiptNumber", row.receiptNumber());
            dto.put("purchaseOrderId", row.purchaseOrderId());
            dto.put("poNumber", row.poNumber());
            dto.put("supplierId", row.supplierId());
            dto.put("supplierName", row.supplierName());
            if (includeVariantColumns) {
                dto.put("variantId", row.variantId());
                dto.put("productName", row.productName());
                dto.put("sku", row.sku());
                dto.put("variantLabel", row.variantLabel());
            }
            dto.put("purchaseDate", row.purchaseDate());
            dto.put("receivedAt", row.receivedAt());
            dto.put("quantity", row.quantity());
            if (canSeeMoney) {
                dto.put("unitCost", row.unitCost());
                dto.put(
                        "lineTotal",
                        ReceiptValuation.lineValue(row.quantity(), row.unitCost()).amount());
                dto.put("changePercent", row.changePercent());
                dto.put("priceRiseFlag", row.priceRiseFlag());
            }
            rowDtos.add(dto);
        }

        PageResponse<Map<String, Object>> page =
                PageResponse.of(new PageImpl<>(rowDtos, pageable, total));

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("items", page.items());
        response.put("page", page.page());
        response.put("size", page.size());
        response.put("totalItems", page.totalItems());
        response.put("totalPages", page.totalPages());
        response.put("hasNext", page.hasNext());

        if (canSeeMoney) {
            List<PurchaseHistoryStats.PurchasePoint> points =
                    new ArrayList<>(filteredChronological.size());
            for (HistoryRow row : filteredChronological) {
                points.add(
                        new PurchaseHistoryStats.PurchasePoint(
                                row.receivedAt(),
                                row.supplierId(),
                                row.supplierName(),
                                row.quantity(),
                                row.unitCost()));
            }
            PurchaseHistoryStats.Stats stats = PurchaseHistoryStats.compute(points);
            Map<String, Object> statsDto = new LinkedHashMap<>();
            statsDto.put(
                    "lastUnitCost",
                    stats.lastUnitCost() == null ? null : stats.lastUnitCost().amount());
            statsDto.put(
                    "lastPurchaseDate",
                    filteredChronological.isEmpty()
                            ? null
                            : filteredChronological
                                    .get(filteredChronological.size() - 1)
                                    .purchaseDate());
            statsDto.put(
                    "lastSupplierId",
                    stats.lastPurchase() == null ? null : stats.lastPurchase().supplierId());
            statsDto.put(
                    "lastSupplierName",
                    stats.lastPurchase() == null ? null : stats.lastPurchase().supplierName());
            statsDto.put(
                    "minUnitCost",
                    stats.minUnitCost() == null ? null : stats.minUnitCost().amount());
            statsDto.put(
                    "maxUnitCost",
                    stats.maxUnitCost() == null ? null : stats.maxUnitCost().amount());
            statsDto.put(
                    "weightedAverageCost",
                    stats.weightedAverageCost() == null
                            ? null
                            : stats.weightedAverageCost().amount());
            statsDto.put("totalQuantity", stats.totalQuantity());
            statsDto.put("purchaseCount", stats.purchaseCount());
            response.put("stats", statsDto);

            int trendStart = Math.max(0, filteredChronological.size() - MAX_TREND_POINTS);
            List<HistoryRow> trendSlice =
                    filteredChronological.subList(trendStart, filteredChronological.size());
            List<Map<String, Object>> trendDtos = new ArrayList<>(trendSlice.size());
            for (HistoryRow row : trendSlice) {
                Map<String, Object> pt = new LinkedHashMap<>();
                pt.put("date", row.purchaseDate());
                pt.put("receivedAt", row.receivedAt());
                pt.put("unitCost", row.unitCost());
                pt.put("quantity", row.quantity());
                pt.put("supplierId", row.supplierId());
                pt.put("supplierName", row.supplierName());
                pt.put("receiptNumber", row.receiptNumber());
                trendDtos.add(pt);
            }
            response.put("trend", trendDtos);
        }

        return response;
    }

    private static Map<String, Object> emptyRestockResponse(
            Location location, int defaultReorderPoint) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("locationId", location.getId());
        response.put("locationCode", location.getCode());
        response.put("locationName", location.getName());
        response.put("defaultReorderPoint", defaultReorderPoint);
        response.put("totalItems", 0);
        response.put("groups", List.of());
        response.put("unassignedItems", List.of());
        return response;
    }

    private static boolean matchesSupplierHistoryQuery(
            HistoryRow row, Map<UUID, String> productCodes, String needle) {
        String pCode = productCodes.get(row.variantId());
        return (row.productName() != null
                        && row.productName().toLowerCase(Locale.ROOT).contains(needle))
                || (row.sku() != null && row.sku().toLowerCase(Locale.ROOT).contains(needle))
                || (row.barcode() != null
                        && row.barcode().toLowerCase(Locale.ROOT).contains(needle))
                || (pCode != null && pCode.toLowerCase(Locale.ROOT).contains(needle));
    }

    private record ReceiptObservation(GoodsReceipt receipt, GoodsReceiptLine line) {}

    private record SupplierComparisonEntry(
            String supplierName,
            boolean preferred,
            Instant lastPurchasedAt,
            Map<String, Object> dto) {}

    private record HistoryRow(
            UUID receiptLineId,
            UUID receiptId,
            String receiptNumber,
            UUID purchaseOrderId,
            String poNumber,
            UUID supplierId,
            String supplierName,
            UUID variantId,
            String productName,
            String sku,
            String barcode,
            String variantLabel,
            LocalDate purchaseDate,
            Instant receivedAt,
            int quantity,
            BigDecimal unitCost,
            BigDecimal changePercent,
            boolean priceRiseFlag) {}
}
