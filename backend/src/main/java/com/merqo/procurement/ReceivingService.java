package com.merqo.procurement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.inventory.InventoryCommand;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.domain.MovementType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.domain.ProcurementRuleException;
import com.merqo.procurement.domain.ProcurementVisibility;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.domain.PurchaseOrderTransitions;
import com.merqo.procurement.domain.ReceiptValuation;
import com.merqo.procurement.domain.ReceivingRules;
import com.merqo.procurement.domain.SupplierPaymentRules;
import com.merqo.procurement.persistence.GoodsReceipt;
import com.merqo.procurement.persistence.GoodsReceiptLine;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.GoodsReceiptRepository;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.PurchaseOrderStatusHistory;
import com.merqo.procurement.persistence.PurchaseOrderStatusHistoryRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierLedgerEntry;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.tenancy.NumberService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Application service for goods receiving against purchase orders, quick purchases, and querying
 * goods receipt notes (GRNs).
 *
 * <p>Responsibility: enforce location-scoped {@code PO_RECEIVE}, validate quantities and price
 * variance via {@link ReceivingRules}, compute values via {@link ReceiptValuation}, update stock
 * exclusively via {@link InventoryService#receive(InventoryCommand)} in deterministic {@code
 * variantId} order, append {@link VariantCostHistory} only when unit cost changes, append one
 * {@code PURCHASE} entry to {@link SupplierLedgerEntryRepository}, advance PO status through {@link
 * PurchaseOrderTransitions}, and guarantee idempotency and concurrency safety.
 *
 * <p>OOP concept: <b>Transactional Facade &amp; Service Composition</b> — coordinates inventory,
 * cost history, PO lifecycle, and supplier ledger updates atomically without duplicating logic.
 */
@Service
public class ReceivingService {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository poLineRepository;
    private final PurchaseOrderStatusHistoryRepository poHistoryRepository;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final SupplierLedgerEntryRepository ledgerEntryRepository;
    private final SupplierRepository supplierRepository;
    private final LocationRepository locationRepository;
    private final AppUserRepository userRepository;
    private final VariantCostHistoryRepository costHistoryRepository;
    private final PurchaseOrderService purchaseOrderService;
    private final InventoryService inventoryService;
    private final SettingService settingService;
    private final AuditService auditService;
    private final NumberService numberService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public ReceivingService(
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository poLineRepository,
            PurchaseOrderStatusHistoryRepository poHistoryRepository,
            GoodsReceiptRepository goodsReceiptRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            SupplierLedgerEntryRepository ledgerEntryRepository,
            SupplierRepository supplierRepository,
            LocationRepository locationRepository,
            AppUserRepository userRepository,
            VariantCostHistoryRepository costHistoryRepository,
            PurchaseOrderService purchaseOrderService,
            InventoryService inventoryService,
            SettingService settingService,
            AuditService auditService,
            NumberService numberService,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.poLineRepository = poLineRepository;
        this.poHistoryRepository = poHistoryRepository;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.supplierRepository = supplierRepository;
        this.locationRepository = locationRepository;
        this.userRepository = userRepository;
        this.costHistoryRepository = costHistoryRepository;
        this.purchaseOrderService = purchaseOrderService;
        this.inventoryService = inventoryService;
        this.settingService = settingService;
        this.auditService = auditService;
        this.numberService = numberService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Records a goods receipt against a purchase order with server time and idempotency. */
    public ReceiveOutcome receive(
            AccessContext context, UUID poId, ReceiveInput input, String idempotencyKey) {
        return receiveInternal(context, poId, input, idempotencyKey, null, null);
    }

    /**
     * Internal receiving entry point supporting explicit timestamp and demo key for the demo seeder
     * only.
     */
    public ReceiveOutcome receiveInternal(
            AccessContext context,
            UUID poId,
            ReceiveInput input,
            String idempotencyKey,
            Instant explicitNow,
            String demoKey) {
        String trimmedKey = requireIdempotencyKey(idempotencyKey);
        ValidatedReceiveRequest validated = prevalidateReceiveInput(context, poId, input);
        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);

        try {
            return transactionTemplate.execute(
                    status ->
                            executeReceiveInTx(
                                    context,
                                    poId,
                                    validated,
                                    trimmedKey,
                                    explicitNow,
                                    demoKey,
                                    canSeeMoney));
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, "ux_goods_receipts_supplier_challan")) {
                throw new ConflictException(
                        ErrorCodes.DUPLICATE_SUPPLIER_INVOICE,
                        "Challan number '"
                                + validated.challanNumber()
                                + "' has already been recorded for this supplier.");
            }
            if (hasConstraint(ex, "ux_goods_receipts_po_idempotency")) {
                GoodsReceipt winner =
                        goodsReceiptRepository
                                .findByPurchaseOrderIdAndIdempotencyKey(poId, trimmedKey)
                                .orElseThrow(() -> ex);
                return replayReceipt(winner, validated.requestHash(), canSeeMoney);
            }
            throw ex;
        }
    }

    /**
     * Creates a QUICK purchase order, approves it, and receives every line in full inside a single
     * ACID transaction by composing {@link PurchaseOrderService} and {@link ReceivingService}.
     */
    public QuickPurchaseOutcome quickPurchase(
            AccessContext context, QuickPurchaseInput input, String idempotencyKey) {
        return quickPurchaseInternal(context, input, idempotencyKey, null, null);
    }

    /**
     * Internal quick purchase entry point supporting explicit timestamp and demo key for the demo
     * seeder only.
     */
    public QuickPurchaseOutcome quickPurchaseInternal(
            AccessContext context,
            QuickPurchaseInput input,
            String idempotencyKey,
            Instant explicitNow,
            String demoKey) {
        String trimmedKey = requireIdempotencyKey(idempotencyKey);
        if (!context.isOwner()) {
            context.requireGlobal(Permission.PO_CREATE);
            context.requireGlobal(Permission.PO_APPROVE);
            context.requireInScope(input.destinationLocationId());
            context.require(Permission.PO_RECEIVE, input.destinationLocationId());
        } else if (input.destinationLocationId() == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Destination location is required.");
        }

        if (input.supplierId() == null) {
            throw new ValidationException(ErrorCodes.VALIDATION_FAILED, "Supplier is required.");
        }
        if (input.lines() == null || input.lines().isEmpty()) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_EMPTY, 422, "A quick purchase must contain at least one line.");
        }
        String challanNumber = ProcurementFormatting.trimToNull(input.challanNumber());
        String note = ProcurementFormatting.trimToNull(input.note());
        SupplierPaymentRules.rejectCardNumberInText(challanNumber);
        SupplierPaymentRules.rejectCardNumberInText(note);

        List<PurchaseOrderService.PoLineInput> poLines = new ArrayList<>(input.lines().size());
        for (QuickPurchaseLineInput line : input.lines()) {
            if (line.variantId() == null) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Variant id is required on every line.");
            }
            if (line.quantity() <= 0) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID, 422, "Line quantity must be positive.");
            }
            if (line.unitCost() == null || line.unitCost().signum() < 0) {
                throw new ProcurementRuleException(
                        ErrorCodes.PO_LINE_INVALID,
                        422,
                        "A non-negative unit cost is required on every quick purchase line.");
            }
            poLines.add(
                    new PurchaseOrderService.PoLineInput(
                            line.variantId(), line.quantity(), Money.of(line.unitCost()).amount()));
        }

        String requestHash = hashQuickPurchase(input, challanNumber, note);

        Optional<PurchaseOrder> existingQuick =
                purchaseOrderRepository.findByQuickIdempotencyKey(trimmedKey);
        if (existingQuick.isPresent()) {
            return replayQuickPurchase(context, existingQuick.get(), requestHash);
        }

        try {
            return transactionTemplate.execute(
                    status ->
                            executeQuickPurchaseInTx(
                                    context,
                                    input,
                                    poLines,
                                    challanNumber,
                                    note,
                                    trimmedKey,
                                    requestHash,
                                    explicitNow,
                                    demoKey));
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, "ux_purchase_orders_quick_idempotency")) {
                PurchaseOrder winner =
                        purchaseOrderRepository
                                .findByQuickIdempotencyKey(trimmedKey)
                                .orElseThrow(() -> ex);
                return replayQuickPurchase(context, winner, requestHash);
            }
            if (hasConstraint(ex, "ux_goods_receipts_supplier_challan")) {
                throw new ConflictException(
                        ErrorCodes.DUPLICATE_SUPPLIER_INVOICE,
                        "Challan number '"
                                + challanNumber
                                + "' has already been recorded for this supplier.");
            }
            throw ex;
        }
    }

    /** Lists all goods receipts for a specific purchase order respecting visibility and scope. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listReceiptsForPo(AccessContext context, UUID poId) {
        boolean hasSupplierView = context.can(Permission.SUPPLIER_VIEW);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        if (!hasSupplierView && receiveLocations.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view goods receipts.");
        }
        PurchaseOrder po = purchaseOrderService.requirePo(poId);
        if (!hasSupplierView
                && (!receiveLocations.contains(po.getDestinationLocationId())
                        || !po.getStatus().isReceivable())) {
            throw new NotFoundException("The requested record was not found.");
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        List<GoodsReceipt> receipts =
                goodsReceiptRepository.findByPurchaseOrderIdOrderByReceivedAtDesc(poId);
        return toReceiptSummaryList(receipts, canSeeMoney);
    }

    /** Lists goods receipts with optional filters respecting caller scope and money visibility. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listReceipts(
            AccessContext context,
            UUID purchaseOrderId,
            UUID supplierId,
            UUID locationId,
            LocalDate fromDate,
            LocalDate toDate) {
        boolean hasSupplierView = context.can(Permission.SUPPLIER_VIEW);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        if (!hasSupplierView && receiveLocations.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view goods receipts.");
        }
        if (!hasSupplierView && locationId != null && !receiveLocations.contains(locationId)) {
            throw new NotFoundException("The requested record was not found.");
        }

        List<GoodsReceipt> all = goodsReceiptRepository.findAllByOrderByReceivedAtDesc();
        List<GoodsReceipt> filtered = new ArrayList<>();
        for (GoodsReceipt gr : all) {
            if (!hasSupplierView && !receiveLocations.contains(gr.getLocationId())) {
                continue;
            }
            if (purchaseOrderId != null && !gr.getPurchaseOrderId().equals(purchaseOrderId)) {
                continue;
            }
            if (supplierId != null && !gr.getSupplierId().equals(supplierId)) {
                continue;
            }
            if (locationId != null && !gr.getLocationId().equals(locationId)) {
                continue;
            }
            if (fromDate != null || toDate != null) {
                LocalDate receivedDhaka =
                        gr.getReceivedAt().atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
                if (fromDate != null && receivedDhaka.isBefore(fromDate)) {
                    continue;
                }
                if (toDate != null && receivedDhaka.isAfter(toDate)) {
                    continue;
                }
            }
            filtered.add(gr);
        }

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        return toReceiptSummaryList(filtered, canSeeMoney);
    }

    /** Loads a single goods receipt detail respecting scope and money visibility. */
    @Transactional(readOnly = true)
    public Map<String, Object> getReceipt(AccessContext context, UUID id) {
        boolean hasSupplierView = context.can(Permission.SUPPLIER_VIEW);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        if (!hasSupplierView && receiveLocations.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view goods receipts.");
        }

        GoodsReceipt receipt =
                goodsReceiptRepository
                        .findById(id)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        if (!hasSupplierView && !receiveLocations.contains(receipt.getLocationId())) {
            throw new NotFoundException("The requested record was not found.");
        }
        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        return buildReceiptDetailDto(receipt, canSeeMoney);
    }

    private QuickPurchaseOutcome executeQuickPurchaseInTx(
            AccessContext context,
            QuickPurchaseInput input,
            List<PurchaseOrderService.PoLineInput> poLines,
            String challanNumber,
            String note,
            String idempotencyKey,
            String requestHash,
            Instant explicitNow,
            String demoKey) {
        Optional<PurchaseOrder> existing =
                purchaseOrderRepository.findByQuickIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replayQuickPurchase(context, existing.get(), requestHash);
        }

        String poDemoKey = demoKey == null ? null : demoKey + "-po";
        String grnDemoKey = demoKey == null ? null : demoKey + "-grn";

        PurchaseOrderService.SavePoInput savePoInput =
                new PurchaseOrderService.SavePoInput(
                        input.supplierId(),
                        input.destinationLocationId(),
                        input.expectedDate(),
                        note,
                        PurchaseOrder.Source.QUICK,
                        poLines,
                        poDemoKey);
        Map<String, Object> draftDto =
                purchaseOrderService.createDraftInternal(
                        context, savePoInput, explicitNow, idempotencyKey, requestHash);
        UUID poId = UUID.fromString(draftDto.get("id").toString());

        purchaseOrderService.approveInternal(context, poId, explicitNow, true);

        List<PurchaseOrderLine> createdLines =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId);
        Map<UUID, UUID> poLineByVariant = new LinkedHashMap<>();
        for (PurchaseOrderLine l : createdLines) {
            poLineByVariant.put(l.getVariantId(), l.getId());
        }

        List<ReceiveLineInput> receiveLines = new ArrayList<>(input.lines().size());
        for (QuickPurchaseLineInput line : input.lines()) {
            UUID poLineId = poLineByVariant.get(line.variantId());
            receiveLines.add(
                    new ReceiveLineInput(
                            poLineId, line.quantity(), Money.of(line.unitCost()).amount(), null));
        }

        String receiveKey = "quick:" + ProcurementFormatting.sha256Hex(idempotencyKey);
        ValidatedReceiveRequest validatedReceive =
                prevalidateReceiveInput(
                        context, poId, new ReceiveInput(receiveLines, challanNumber, note));
        ReceiveOutcome receiptOutcome =
                executeReceiveInTx(
                        context, poId, validatedReceive, receiveKey, explicitNow, grnDemoKey, true);

        Map<String, Object> poDetail = purchaseOrderService.getPurchaseOrder(context, poId);
        Map<String, Object> receiptBody = receiptOutcome.body();

        auditService.record(
                new AuditEvent.Builder(AuditAction.QUICK_PURCHASE_RECORDED, "purchase_orders")
                        .entityId(poId)
                        .locationId(input.destinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("poNumber", poDetail.get("poNumber"))
                        .added("receiptNumber", receiptBody.get("receiptNumber"))
                        .added("supplierId", input.supplierId())
                        .added("totalValue", receiptBody.get("totalValue"))
                        .build());

        return new QuickPurchaseOutcome(buildQuickPurchaseBody(poDetail, receiptBody), true);
    }

    private QuickPurchaseOutcome replayQuickPurchase(
            AccessContext context, PurchaseOrder existingPo, String requestHash) {
        if (!requestHash.equals(existingPo.getQuickRequestHash())) {
            throw new ConflictException(
                    ErrorCodes.IDEMPOTENCY_CONFLICT,
                    "This Idempotency-Key was already used with a different quick purchase payload.");
        }
        Map<String, Object> poDetail =
                purchaseOrderService.getPurchaseOrder(context, existingPo.getId());
        List<GoodsReceipt> receipts =
                goodsReceiptRepository.findByPurchaseOrderIdOrderByReceivedAtDesc(
                        existingPo.getId());
        Map<String, Object> receiptBody =
                receipts.isEmpty()
                        ? Map.of()
                        : buildReceiptDetailDto(
                                receipts.get(0),
                                ProcurementVisibility.canSeePurchaseMoney(context));
        return new QuickPurchaseOutcome(buildQuickPurchaseBody(poDetail, receiptBody), false);
    }

    private Map<String, Object> buildQuickPurchaseBody(
            Map<String, Object> poDetail, Map<String, Object> receiptBody) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", poDetail.get("id"));
        body.put("poNumber", poDetail.get("poNumber"));
        body.put("status", poDetail.get("status"));
        body.put("receiptId", receiptBody.get("id"));
        body.put("receiptNumber", receiptBody.get("receiptNumber"));
        if (receiptBody.containsKey("totalValue")) {
            body.put("totalValue", receiptBody.get("totalValue"));
        }
        body.put("purchaseOrder", poDetail);
        body.put("receipt", receiptBody);
        return body;
    }

    private ReceiveOutcome executeReceiveInTx(
            AccessContext context,
            UUID poId,
            ValidatedReceiveRequest validated,
            String idempotencyKey,
            Instant explicitNow,
            String demoKey,
            boolean canSeeMoney) {
        PurchaseOrder po = purchaseOrderService.requirePoForUpdate(poId);
        context.requireInScope(po.getDestinationLocationId());
        context.require(Permission.PO_RECEIVE, po.getDestinationLocationId());

        Optional<GoodsReceipt> existingReceipt =
                goodsReceiptRepository.findByPurchaseOrderIdAndIdempotencyKey(poId, idempotencyKey);
        if (existingReceipt.isPresent()) {
            return replayReceipt(existingReceipt.get(), validated.requestHash(), canSeeMoney);
        }

        ReceivingRules.requireReceivable(po.getStatus());

        if (validated.challanNumber() != null
                && goodsReceiptRepository.existsBySupplierIdAndChallanNumber(
                        po.getSupplierId(), validated.challanNumber())) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_SUPPLIER_INVOICE,
                    "Challan number '"
                            + validated.challanNumber()
                            + "' has already been recorded for this supplier.");
        }

        List<PurchaseOrderLine> poLines =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId);
        Map<UUID, PurchaseOrderLine> poLineMap = new LinkedHashMap<>();
        List<UUID> poLineIds = new ArrayList<>(poLines.size());
        for (PurchaseOrderLine line : poLines) {
            poLineMap.put(line.getId(), line);
            poLineIds.add(line.getId());
        }

        Map<UUID, Integer> alreadyReceived = sumReceivedByLine(poLineIds);
        BigDecimal tolerancePercent =
                settingService.get(
                        SettingKey.PROCUREMENT_OVER_RECEIPT_TOLERANCE_PERCENT, BigDecimal.class);
        BigDecimal variancePercent =
                settingService.get(SettingKey.PROCUREMENT_PRICE_VARIANCE_PERCENT, BigDecimal.class);

        List<PreparedReceiptLine> preparedLines = new ArrayList<>(validated.lines().size());
        List<ReceiptValuation.LineCost> lineCosts = new ArrayList<>(validated.lines().size());
        Map<UUID, Integer> receivedNowByPoLine = new LinkedHashMap<>();

        for (ReceiveLineInput lineInput : validated.lines()) {
            PurchaseOrderLine poLine = poLineMap.get(lineInput.poLineId());
            if (poLine == null) {
                throw new NotFoundException("The requested record was not found.");
            }
            BigDecimal effectiveCost =
                    lineInput.unitCost() != null
                            ? Money.of(lineInput.unitCost()).amount()
                            : poLine.getUnitCost();
            String lineNote = ProcurementFormatting.trimToNull(lineInput.note());
            String effectiveLineNote = lineNote != null ? lineNote : validated.note();

            int priorQty = alreadyReceived.getOrDefault(poLine.getId(), 0);
            ReceivingRules.LineValidationResult validation =
                    ReceivingRules.validateLine(
                            poLine.getQuantityOrdered(),
                            priorQty,
                            lineInput.quantity(),
                            tolerancePercent,
                            poLine.getUnitCost(),
                            effectiveCost,
                            variancePercent,
                            effectiveLineNote);

            String overReceiptNote = validation.overReceipt() ? effectiveLineNote : null;
            String priceChangedNote = validation.priceVarianceExceeded() ? effectiveLineNote : null;

            preparedLines.add(
                    new PreparedReceiptLine(
                            poLine,
                            lineInput.quantity(),
                            effectiveCost,
                            effectiveLineNote,
                            priceChangedNote,
                            overReceiptNote));
            lineCosts.add(new ReceiptValuation.LineCost(lineInput.quantity(), effectiveCost));
            receivedNowByPoLine.put(poLine.getId(), lineInput.quantity());
        }

        Money totalValue = ReceiptValuation.totalValue(lineCosts);
        Instant effectiveNow = explicitNow != null ? explicitNow : Instant.now(clock);
        String receiptNumber =
                ProcurementFormatting.humanNumber(
                        "GRN", numberService.next(NumberService.GOODS_RECEIPT_NUMBER));

        GoodsReceipt receipt =
                new GoodsReceipt(
                        UUID.randomUUID(),
                        receiptNumber,
                        po.getId(),
                        po.getSupplierId(),
                        po.getDestinationLocationId(),
                        validated.challanNumber(),
                        validated.note(),
                        context.getUserId(),
                        effectiveNow,
                        idempotencyKey,
                        validated.requestHash(),
                        totalValue.amount());
        if (demoKey != null && !demoKey.isBlank()) {
            receipt.setDemoKey(demoKey.trim());
        }
        goodsReceiptRepository.saveAndFlush(receipt);

        // Lock inventory balances and update cost history in deterministic variantId order.
        preparedLines.sort(Comparator.comparing(p -> p.poLine().getVariantId()));
        List<GoodsReceiptLine> savedLines = new ArrayList<>(preparedLines.size());
        for (PreparedReceiptLine prepared : preparedLines) {
            PurchaseOrderLine poLine = prepared.poLine();
            GoodsReceiptLine grLine =
                    new GoodsReceiptLine(
                            UUID.randomUUID(),
                            receipt.getId(),
                            poLine.getId(),
                            poLine.getVariantId(),
                            poLine.getProductNameSnapshot(),
                            poLine.getSkuSnapshot(),
                            poLine.getBarcodeSnapshot(),
                            poLine.getColorSnapshot(),
                            poLine.getSizeSnapshot(),
                            prepared.quantity(),
                            prepared.effectiveUnitCost(),
                            poLine.getUnitCost(),
                            prepared.priceChangedNote(),
                            prepared.overReceiptNote());
            savedLines.add(goodsReceiptLineRepository.save(grLine));

            inventoryService.receive(
                    new InventoryCommand(
                            po.getDestinationLocationId(),
                            poLine.getVariantId(),
                            prepared.quantity(),
                            MovementType.PURCHASE_RECEIPT,
                            "GOODS_RECEIPT",
                            receipt.getId(),
                            null,
                            prepared.effectiveNote(),
                            prepared.effectiveUnitCost(),
                            context.getUserId(),
                            null));

            appendCostHistoryIfChanged(
                    poLine.getVariantId(),
                    prepared.effectiveUnitCost(),
                    receipt.getId(),
                    context.getUserId(),
                    effectiveNow);
        }

        if (totalValue.amount().signum() > 0) {
            String ledgerNumber =
                    ProcurementFormatting.humanNumber(
                            "LED", numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER));
            LocalDate entryDateDhaka =
                    effectiveNow.atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
            String ledgerNote = "Goods receipt " + receipt.getReceiptNumber();
            SupplierLedgerEntry purchaseEntry =
                    new SupplierLedgerEntry(
                            UUID.randomUUID(),
                            ledgerNumber,
                            po.getSupplierId(),
                            LedgerEntryType.PURCHASE,
                            totalValue.amount(),
                            entryDateDhaka,
                            po.getId(),
                            receipt.getId(),
                            null,
                            validated.challanNumber(),
                            ledgerNote,
                            null,
                            null,
                            context.getUserId(),
                            effectiveNow);
            if (demoKey != null && !demoKey.isBlank()) {
                purchaseEntry.setDemoKey(demoKey.trim() + "-led");
            }
            ledgerEntryRepository.save(purchaseEntry);
        }

        List<ReceivingRules.LineProgress> progressList = new ArrayList<>(poLines.size());
        for (PurchaseOrderLine poLine : poLines) {
            int prior = alreadyReceived.getOrDefault(poLine.getId(), 0);
            int added = receivedNowByPoLine.getOrDefault(poLine.getId(), 0);
            progressList.add(
                    new ReceivingRules.LineProgress(poLine.getQuantityOrdered(), prior + added));
        }

        PurchaseOrderStatus fromStatus = po.getStatus();
        PurchaseOrderStatus nextStatus = ReceivingRules.nextStatus(progressList);
        PurchaseOrderTransitions.require(fromStatus, nextStatus);
        po.applyReceivingStatus(nextStatus, effectiveNow);
        purchaseOrderRepository.save(po);

        poHistoryRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        fromStatus,
                        nextStatus,
                        context.getUserId(),
                        receipt.getReceiptNumber(),
                        validated.note(),
                        effectiveNow));

        auditService.record(
                new AuditEvent.Builder(AuditAction.GOODS_RECEIVED, "goods_receipts")
                        .entityId(receipt.getId())
                        .locationId(po.getDestinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("receiptNumber", receipt.getReceiptNumber())
                        .added("poNumber", po.getPoNumber())
                        .added("supplierId", po.getSupplierId())
                        .added("challanNumber", receipt.getChallanNumber())
                        .added("lineCount", savedLines.size())
                        .added("totalValue", receipt.getTotalValue())
                        .added("poStatus", nextStatus.name())
                        .build());

        return new ReceiveOutcome(buildReceiptDetailDto(receipt, canSeeMoney), true);
    }

    private void appendCostHistoryIfChanged(
            UUID variantId,
            BigDecimal newUnitCost,
            UUID receiptId,
            UUID actorUserId,
            Instant effectiveNow) {
        Optional<VariantCostHistory> latestAtTime =
                costHistoryRepository.findByVariantIdOrderByEffectiveFromDesc(variantId).stream()
                        .filter(row -> !row.getEffectiveFrom().isAfter(effectiveNow))
                        .findFirst();
        if (latestAtTime.isPresent() && latestAtTime.get().getValue().compareTo(newUnitCost) == 0) {
            return;
        }
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        variantId,
                        newUnitCost,
                        effectiveNow,
                        VariantCostHistory.SourceType.PURCHASE,
                        receiptId,
                        actorUserId,
                        effectiveNow));
    }

    private ReceiveOutcome replayReceipt(
            GoodsReceipt existing, String requestHash, boolean canSeeMoney) {
        if (!requestHash.equals(existing.getRequestHash())) {
            throw new ConflictException(
                    ErrorCodes.IDEMPOTENCY_CONFLICT,
                    "This Idempotency-Key was already used with a different receipt payload.");
        }
        return new ReceiveOutcome(buildReceiptDetailDto(existing, canSeeMoney), false);
    }

    private ValidatedReceiveRequest prevalidateReceiveInput(
            AccessContext context, UUID poId, ReceiveInput input) {
        if (input == null || input.lines() == null || input.lines().isEmpty()) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "At least one receipt line is required.");
        }

        String challanNumber = ProcurementFormatting.trimToNull(input.challanNumber());
        String note = ProcurementFormatting.trimToNull(input.note());
        SupplierPaymentRules.rejectCardNumberInText(challanNumber);
        SupplierPaymentRules.rejectCardNumberInText(note);

        boolean canOverrideCost = ProcurementVisibility.canOverrideReceiptCost(context);
        Set<UUID> seenPoLines = new LinkedHashSet<>();
        for (ReceiveLineInput line : input.lines()) {
            if (line.poLineId() == null) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED, "Purchase order line id is required.");
            }
            if (!seenPoLines.add(line.poLineId())) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Duplicate purchase order line in receipt request.");
            }
            if (!canOverrideCost && line.unitCost() != null) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "Only users with PO_APPROVE or the owner may override receipt unit cost.");
            }
            SupplierPaymentRules.rejectCardNumberInText(line.note());
        }

        String requestHash = hashReceiveRequest(poId, challanNumber, note, input.lines());
        return new ValidatedReceiveRequest(
                List.copyOf(input.lines()), challanNumber, note, requestHash);
    }

    private Map<UUID, Integer> sumReceivedByLine(List<UUID> poLineIds) {
        if (poLineIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Integer> sums = new LinkedHashMap<>();
        for (GoodsReceiptLine grLine :
                goodsReceiptLineRepository.findByPurchaseOrderLineIdIn(poLineIds)) {
            sums.merge(grLine.getPurchaseOrderLineId(), grLine.getQuantity(), Integer::sum);
        }
        return sums;
    }

    private List<Map<String, Object>> toReceiptSummaryList(
            List<GoodsReceipt> receipts, boolean canSeeMoney) {
        if (receipts.isEmpty()) {
            return List.of();
        }
        List<UUID> receiptIds = receipts.stream().map(GoodsReceipt::getId).toList();
        Map<UUID, List<GoodsReceiptLine>> linesByReceipt = new LinkedHashMap<>();
        for (GoodsReceiptLine line :
                goodsReceiptLineRepository.findByGoodsReceiptIdIn(receiptIds)) {
            linesByReceipt
                    .computeIfAbsent(line.getGoodsReceiptId(), k -> new ArrayList<>())
                    .add(line);
        }

        Set<UUID> poIds = new LinkedHashSet<>();
        Set<UUID> supplierIds = new LinkedHashSet<>();
        Set<UUID> locationIds = new LinkedHashSet<>();
        Set<UUID> userIds = new LinkedHashSet<>();
        for (GoodsReceipt gr : receipts) {
            poIds.add(gr.getPurchaseOrderId());
            supplierIds.add(gr.getSupplierId());
            locationIds.add(gr.getLocationId());
            userIds.add(gr.getReceivedBy());
        }

        Map<UUID, PurchaseOrder> pos = new LinkedHashMap<>();
        for (PurchaseOrder po : purchaseOrderRepository.findAllById(poIds)) {
            pos.put(po.getId(), po);
        }
        Map<UUID, Supplier> suppliers = new LinkedHashMap<>();
        for (Supplier s : supplierRepository.findAllById(supplierIds)) {
            suppliers.put(s.getId(), s);
        }
        Map<UUID, Location> locations = new LinkedHashMap<>();
        for (Location l : locationRepository.findAllById(locationIds)) {
            locations.put(l.getId(), l);
        }
        Map<UUID, String> usernames = new LinkedHashMap<>();
        for (AppUser u : userRepository.findAllById(userIds)) {
            usernames.put(u.getId(), u.getUsername());
        }

        List<Map<String, Object>> rows = new ArrayList<>(receipts.size());
        for (GoodsReceipt gr : receipts) {
            PurchaseOrder po = pos.get(gr.getPurchaseOrderId());
            Supplier supplier = suppliers.get(gr.getSupplierId());
            Location location = locations.get(gr.getLocationId());
            List<GoodsReceiptLine> grLines = linesByReceipt.getOrDefault(gr.getId(), List.of());
            int totalQty = grLines.stream().mapToInt(GoodsReceiptLine::getQuantity).sum();

            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("id", gr.getId());
            dto.put("receiptNumber", gr.getReceiptNumber());
            dto.put("purchaseOrderId", gr.getPurchaseOrderId());
            dto.put("poNumber", po != null ? po.getPoNumber() : null);
            dto.put("poStatus", po != null ? po.getStatus().name() : null);
            dto.put("supplierId", gr.getSupplierId());
            dto.put("supplierName", supplier != null ? supplier.getName() : null);
            dto.put("locationId", gr.getLocationId());
            dto.put("locationCode", location != null ? location.getCode() : null);
            dto.put("locationName", location != null ? location.getName() : null);
            dto.put("challanNumber", gr.getChallanNumber());
            dto.put("note", gr.getNote());
            dto.put("receivedBy", gr.getReceivedBy());
            dto.put("receivedByUsername", usernames.get(gr.getReceivedBy()));
            dto.put("receivedAt", gr.getReceivedAt());
            dto.put("lineCount", grLines.size());
            dto.put("totalQuantity", totalQty);
            if (canSeeMoney) {
                dto.put("totalValue", gr.getTotalValue());
            }
            rows.add(dto);
        }
        return rows;
    }

    Map<String, Object> buildReceiptDetailDto(GoodsReceipt gr, boolean canSeeMoney) {
        PurchaseOrder po = purchaseOrderRepository.findById(gr.getPurchaseOrderId()).orElse(null);
        Supplier supplier = supplierRepository.findById(gr.getSupplierId()).orElse(null);
        Location location = locationRepository.findById(gr.getLocationId()).orElse(null);
        String username =
                userRepository.findById(gr.getReceivedBy()).map(AppUser::getUsername).orElse(null);
        List<GoodsReceiptLine> lines = goodsReceiptLineRepository.findByGoodsReceiptId(gr.getId());

        int totalQuantity = 0;
        List<Map<String, Object>> lineDtos = new ArrayList<>(lines.size());
        for (GoodsReceiptLine line : lines) {
            totalQuantity += line.getQuantity();
            Map<String, Object> lineDto = new LinkedHashMap<>();
            lineDto.put("id", line.getId());
            lineDto.put("purchaseOrderLineId", line.getPurchaseOrderLineId());
            lineDto.put("variantId", line.getVariantId());
            lineDto.put("productName", line.getProductNameSnapshot());
            lineDto.put("sku", line.getSkuSnapshot());
            lineDto.put("barcode", line.getBarcodeSnapshot());
            lineDto.put("color", line.getColorSnapshot());
            lineDto.put("size", line.getSizeSnapshot());
            lineDto.put(
                    "variantLabel",
                    ProcurementFormatting.variantLabel(
                            line.getColorSnapshot(), line.getSizeSnapshot(), null));
            lineDto.put("quantity", line.getQuantity());
            lineDto.put("priceChangedNote", line.getPriceChangedNote());
            lineDto.put("overReceiptNote", line.getOverReceiptNote());
            if (canSeeMoney) {
                lineDto.put("unitCost", line.getUnitCost());
                lineDto.put("poUnitCost", line.getPoUnitCost());
                lineDto.put(
                        "lineTotal",
                        ReceiptValuation.lineValue(line.getQuantity(), line.getUnitCost())
                                .amount());
            }
            lineDtos.add(lineDto);
        }

        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", gr.getId());
        dto.put("receiptNumber", gr.getReceiptNumber());
        dto.put("purchaseOrderId", gr.getPurchaseOrderId());
        dto.put("poNumber", po != null ? po.getPoNumber() : null);
        dto.put("poStatus", po != null ? po.getStatus().name() : null);
        dto.put("supplierId", gr.getSupplierId());
        dto.put("supplierName", supplier != null ? supplier.getName() : null);
        dto.put("locationId", gr.getLocationId());
        dto.put("locationCode", location != null ? location.getCode() : null);
        dto.put("locationName", location != null ? location.getName() : null);
        dto.put("challanNumber", gr.getChallanNumber());
        dto.put("note", gr.getNote());
        dto.put("receivedBy", gr.getReceivedBy());
        dto.put("receivedByUsername", username);
        dto.put("receivedAt", gr.getReceivedAt());
        dto.put("lineCount", lines.size());
        dto.put("totalQuantity", totalQuantity);
        if (canSeeMoney) {
            dto.put("totalValue", gr.getTotalValue());
        }
        dto.put("lines", lineDtos);
        return dto;
    }

    private static String requireIdempotencyKey(String idempotencyKey) {
        String trimmed = ProcurementFormatting.trimToNull(idempotencyKey);
        if (trimmed == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Idempotency-Key header is required.");
        }
        if (trimmed.length() > 120) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Idempotency-Key header must be at most 120 characters.");
        }
        return trimmed;
    }

    private static String hashReceiveRequest(
            UUID poId, String challanNumber, String note, List<ReceiveLineInput> lines) {
        StringBuilder sb = new StringBuilder();
        sb.append(poId)
                .append('|')
                .append(challanNumber == null ? "" : challanNumber)
                .append('|')
                .append(note == null ? "" : note);
        List<ReceiveLineInput> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparing(ReceiveLineInput::poLineId));
        for (ReceiveLineInput line : sorted) {
            sb.append('|')
                    .append(line.poLineId())
                    .append(':')
                    .append(line.quantity())
                    .append(':')
                    .append(formatDecimalForHash(line.unitCost()))
                    .append(':')
                    .append(
                            ProcurementFormatting.trimToNull(line.note()) == null
                                    ? ""
                                    : ProcurementFormatting.trimToNull(line.note()));
        }
        return ProcurementFormatting.sha256Hex(sb.toString());
    }

    private static String hashQuickPurchase(
            QuickPurchaseInput input, String challanNumber, String note) {
        StringBuilder sb = new StringBuilder();
        sb.append(input.supplierId())
                .append('|')
                .append(input.destinationLocationId())
                .append('|')
                .append(input.expectedDate() == null ? "" : input.expectedDate())
                .append('|')
                .append(challanNumber == null ? "" : challanNumber)
                .append('|')
                .append(note == null ? "" : note);
        List<QuickPurchaseLineInput> sorted = new ArrayList<>(input.lines());
        sorted.sort(Comparator.comparing(QuickPurchaseLineInput::variantId));
        for (QuickPurchaseLineInput line : sorted) {
            sb.append('|')
                    .append(line.variantId())
                    .append(':')
                    .append(line.quantity())
                    .append(':')
                    .append(formatDecimalForHash(line.unitCost()));
        }
        return ProcurementFormatting.sha256Hex(sb.toString());
    }

    private static String formatDecimalForHash(BigDecimal value) {
        if (value == null) {
            return "";
        }
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static boolean hasConstraint(Throwable ex, String constraintName) {
        Throwable cursor = ex;
        while (cursor != null) {
            String message = cursor.getMessage();
            if (message != null && message.contains(constraintName)) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private record ValidatedReceiveRequest(
            List<ReceiveLineInput> lines, String challanNumber, String note, String requestHash) {}

    private record PreparedReceiptLine(
            PurchaseOrderLine poLine,
            int quantity,
            BigDecimal effectiveUnitCost,
            String effectiveNote,
            String priceChangedNote,
            String overReceiptNote) {}

    public record ReceiveLineInput(UUID poLineId, int quantity, BigDecimal unitCost, String note) {}

    public record ReceiveInput(List<ReceiveLineInput> lines, String challanNumber, String note) {}

    public record ReceiveOutcome(Map<String, Object> body, boolean created) {}

    public record QuickPurchaseLineInput(UUID variantId, int quantity, BigDecimal unitCost) {}

    public record QuickPurchaseInput(
            UUID supplierId,
            UUID destinationLocationId,
            LocalDate expectedDate,
            String challanNumber,
            String note,
            List<QuickPurchaseLineInput> lines) {}

    public record QuickPurchaseOutcome(Map<String, Object> body, boolean created) {}
}
