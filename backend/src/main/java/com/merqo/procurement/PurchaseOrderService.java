package com.merqo.procurement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.ContactLinks;
import com.merqo.procurement.domain.PoApprovalPolicy;
import com.merqo.procurement.domain.ProcurementRuleException;
import com.merqo.procurement.domain.ProcurementVisibility;
import com.merqo.procurement.domain.PurchaseMessageBuilder;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.procurement.domain.PurchaseOrderTransitions;
import com.merqo.procurement.domain.PurchaseOrderValidator;
import com.merqo.procurement.domain.ReceiptValuation;
import com.merqo.procurement.domain.SupplierPaymentRules;
import com.merqo.procurement.persistence.GoodsReceiptLine;
import com.merqo.procurement.persistence.GoodsReceiptLineRepository;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.PurchaseOrderStatusHistory;
import com.merqo.procurement.persistence.PurchaseOrderStatusHistoryRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.tenancy.NumberService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Application service for purchase order drafting, editing, approval, sending, cancellation,
 * messaging, and visibility-scoped querying.
 *
 * <p>Responsibility: enforce the PO state transition table ({@link PurchaseOrderTransitions}),
 * draft validation ({@link PurchaseOrderValidator}), approval separation of duties ({@link
 * PoApprovalPolicy}), cost prefill rules, and receive-only visibility for warehouse receivers.
 *
 * <p>OOP concept: <b>Facade &amp; State Machine Delegation</b> — delegates lifecycle rules to pure
 * Java domain classes while maintaining snapshots and append-only status history in one
 * transaction.
 */
@Service
public class PurchaseOrderService {

    private static final Set<PurchaseOrderStatus> RECEIVABLE_STATUSES =
            EnumSet.of(
                    PurchaseOrderStatus.APPROVED,
                    PurchaseOrderStatus.SENT,
                    PurchaseOrderStatus.PARTIALLY_RECEIVED);

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository lineRepository;
    private final PurchaseOrderStatusHistoryRepository historyRepository;
    private final GoodsReceiptLineRepository goodsReceiptLineRepository;
    private final SupplierRepository supplierRepository;
    private final LocationRepository locationRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final VariantBarcodeRepository barcodeRepository;
    private final AppUserRepository userRepository;
    private final SupplierService supplierService;
    private final SettingService settingService;
    private final AuditService auditService;
    private final NumberService numberService;
    private final Clock clock;

    public PurchaseOrderService(
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository lineRepository,
            PurchaseOrderStatusHistoryRepository historyRepository,
            GoodsReceiptLineRepository goodsReceiptLineRepository,
            SupplierRepository supplierRepository,
            LocationRepository locationRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            VariantBarcodeRepository barcodeRepository,
            AppUserRepository userRepository,
            SupplierService supplierService,
            SettingService settingService,
            AuditService auditService,
            NumberService numberService,
            Clock clock) {
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.lineRepository = lineRepository;
        this.historyRepository = historyRepository;
        this.goodsReceiptLineRepository = goodsReceiptLineRepository;
        this.supplierRepository = supplierRepository;
        this.locationRepository = locationRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.barcodeRepository = barcodeRepository;
        this.userRepository = userRepository;
        this.supplierService = supplierService;
        this.settingService = settingService;
        this.auditService = auditService;
        this.numberService = numberService;
        this.clock = clock;
    }

    /**
     * Lists purchase orders matching filters, respecting {@code SUPPLIER_VIEW} vs {@code
     * PO_RECEIVE}-only location scope and money visibility.
     */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPurchaseOrders(
            AccessContext context,
            PurchaseOrderStatus status,
            UUID supplierId,
            UUID destinationLocationId,
            String q,
            LocalDate fromDate,
            LocalDate toDate) {
        boolean hasSupplierView =
                context.can(Permission.SUPPLIER_VIEW)
                        || context.can(Permission.PO_CREATE)
                        || context.can(Permission.PO_APPROVE);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        if (!hasSupplierView && receiveLocations.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view purchase orders.");
        }
        if (!hasSupplierView
                && destinationLocationId != null
                && !receiveLocations.contains(destinationLocationId)) {
            throw new NotFoundException("The requested record was not found.");
        }

        List<PurchaseOrder> all =
                purchaseOrderRepository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"));
        if (all.isEmpty()) {
            return List.of();
        }

        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<PurchaseOrder> candidateOrders = new ArrayList<>();
        for (PurchaseOrder po : all) {
            if (!hasSupplierView) {
                if (!receiveLocations.contains(po.getDestinationLocationId())
                        || !po.getStatus().isReceivable()) {
                    continue;
                }
            }
            if (status != null && po.getStatus() != status) {
                continue;
            }
            if (supplierId != null && !po.getSupplierId().equals(supplierId)) {
                continue;
            }
            if (destinationLocationId != null
                    && !po.getDestinationLocationId().equals(destinationLocationId)) {
                continue;
            }
            if (fromDate != null || toDate != null) {
                LocalDate createdDhaka =
                        po.getCreatedAt().atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
                if (fromDate != null && createdDhaka.isBefore(fromDate)) {
                    continue;
                }
                if (toDate != null && createdDhaka.isAfter(toDate)) {
                    continue;
                }
            }
            candidateOrders.add(po);
        }

        if (candidateOrders.isEmpty()) {
            return List.of();
        }

        List<UUID> poIds = candidateOrders.stream().map(PurchaseOrder::getId).toList();
        List<PurchaseOrderLine> allLines =
                lineRepository.findByPurchaseOrderIdInOrderByLineOrderAsc(poIds);
        Map<UUID, List<PurchaseOrderLine>> linesByPo = new LinkedHashMap<>();
        List<UUID> allLineIds = new ArrayList<>(allLines.size());
        for (PurchaseOrderLine line : allLines) {
            linesByPo.computeIfAbsent(line.getPurchaseOrderId(), k -> new ArrayList<>()).add(line);
            allLineIds.add(line.getId());
        }

        Map<UUID, Integer> receivedByLine = sumReceivedByLine(allLineIds);
        Map<UUID, Supplier> suppliers = loadSuppliers(candidateOrders);
        Map<UUID, Location> locations = loadLocations(candidateOrders);

        List<PurchaseOrder> matched = new ArrayList<>();
        for (PurchaseOrder po : candidateOrders) {
            if (!needle.isEmpty()
                    && !matchesSearch(
                            po,
                            suppliers.get(po.getSupplierId()),
                            linesByPo.getOrDefault(po.getId(), List.of()),
                            needle)) {
                continue;
            }
            matched.add(po);
        }

        boolean canSeeMoney = hasSupplierView && ProcurementVisibility.canSeePurchaseMoney(context);
        List<Map<String, Object>> rows = new ArrayList<>(matched.size());
        for (PurchaseOrder po : matched) {
            rows.add(
                    toSummaryDto(
                            po,
                            suppliers.get(po.getSupplierId()),
                            locations.get(po.getDestinationLocationId()),
                            linesByPo.getOrDefault(po.getId(), List.of()),
                            receivedByLine,
                            canSeeMoney));
        }
        return rows;
    }

    /** Loads full purchase order detail, enforcing receive-only visibility when applicable. */
    @Transactional(readOnly = true)
    public Map<String, Object> getPurchaseOrder(AccessContext context, UUID id) {
        boolean hasSupplierView =
                context.can(Permission.SUPPLIER_VIEW)
                        || context.can(Permission.PO_CREATE)
                        || context.can(Permission.PO_APPROVE);
        Set<UUID> receiveLocations = context.visibleLocationIds(Permission.PO_RECEIVE);
        if (!hasSupplierView && receiveLocations.isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view purchase orders.");
        }

        PurchaseOrder po = requirePo(id);
        if (!hasSupplierView
                && (!receiveLocations.contains(po.getDestinationLocationId())
                        || !po.getStatus().isReceivable())) {
            throw new NotFoundException("The requested record was not found.");
        }

        boolean canSeeMoney = hasSupplierView && ProcurementVisibility.canSeePurchaseMoney(context);
        return buildDetailDto(po, canSeeMoney, List.of());
    }

    /** Creates a new draft purchase order. */
    @Transactional
    public Map<String, Object> createDraft(AccessContext context, SavePoInput input) {
        return createDraftInternal(context, input, null, null, null);
    }

    /** Internal seeding entry point allowing explicit back-dated timestamp. */
    public Map<String, Object> createDraftInternal(
            AccessContext context, SavePoInput input, Instant explicitNow) {
        return createDraftInternal(context, input, explicitNow, null, null);
    }

    Map<String, Object> createDraftInternal(
            AccessContext context,
            SavePoInput input,
            Instant explicitNow,
            String quickIdempotencyKey,
            String quickRequestHash) {
        context.requireGlobal(Permission.PO_CREATE);
        SupplierPaymentRules.rejectCardNumberInText(input.note());

        Supplier supplier =
                supplierRepository
                        .findById(input.supplierId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        Location destination =
                locationRepository
                        .findById(input.destinationLocationId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        ResolvedLines resolved =
                resolveAndValidateLines(supplier, destination, input.lines(), canSeeMoney);

        Instant now = explicitNow != null ? explicitNow : Instant.now(clock);
        String poNumber =
                ProcurementFormatting.humanNumber(
                        "PO", numberService.next(NumberService.PO_NUMBER));
        PurchaseOrder.Source source =
                input.source() == null ? PurchaseOrder.Source.MANUAL : input.source();
        PurchaseOrder po =
                new PurchaseOrder(
                        UUID.randomUUID(),
                        poNumber,
                        supplier.getId(),
                        destination.getId(),
                        ProcurementFormatting.trimToNull(input.note()),
                        input.expectedDate(),
                        source,
                        context.getUserId(),
                        now);
        if (quickIdempotencyKey != null) {
            po.setQuickIdempotency(quickIdempotencyKey, quickRequestHash);
        }
        if (input.demoKey() != null && !input.demoKey().isBlank()) {
            po.setDemoKey(input.demoKey().trim());
        }
        purchaseOrderRepository.saveAndFlush(po);

        persistLines(po.getId(), resolved.lines());

        historyRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        null,
                        PurchaseOrderStatus.DRAFT,
                        context.getUserId(),
                        null,
                        "Draft created",
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_CREATED, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(destination.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("poNumber", po.getPoNumber())
                        .added("supplierId", supplier.getId())
                        .added("destinationLocationId", destination.getId())
                        .added("source", source.name())
                        .added("lineCount", resolved.lines().size())
                        .build());

        return buildDetailDto(po, canSeeMoney, resolved.warnings());
    }

    /** Edits an existing draft purchase order header and replaces its lines. */
    @Transactional
    public Map<String, Object> updateDraft(AccessContext context, UUID id, SavePoInput input) {
        context.requireGlobal(Permission.PO_CREATE);
        SupplierPaymentRules.rejectCardNumberInText(input.note());

        PurchaseOrder po = requirePoForUpdate(id);
        if (!po.getStatus().isEditable()) {
            throw new ProcurementRuleException(
                    ErrorCodes.PO_NOT_EDITABLE,
                    409,
                    "Purchase order "
                            + po.getPoNumber()
                            + " is in status "
                            + po.getStatus()
                            + " and can no longer be edited.");
        }

        Supplier supplier =
                supplierRepository
                        .findById(input.supplierId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        Location destination =
                locationRepository
                        .findById(input.destinationLocationId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));

        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        ResolvedLines resolved =
                resolveAndValidateLines(supplier, destination, input.lines(), canSeeMoney);

        Instant now = Instant.now(clock);
        po.updateDraft(
                supplier.getId(),
                destination.getId(),
                ProcurementFormatting.trimToNull(input.note()),
                input.expectedDate(),
                now);
        purchaseOrderRepository.save(po);

        lineRepository.deleteAllByPurchaseOrderId(po.getId());
        lineRepository.flush();
        persistLines(po.getId(), resolved.lines());

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_UPDATED, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(destination.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("poNumber", po.getPoNumber())
                        .added("supplierId", supplier.getId())
                        .added("destinationLocationId", destination.getId())
                        .added("lineCount", resolved.lines().size())
                        .build());

        return buildDetailDto(po, canSeeMoney, resolved.warnings());
    }

    /** Approves a draft purchase order according to {@link PoApprovalPolicy}. */
    @Transactional
    public Map<String, Object> approve(AccessContext context, UUID id, Instant explicitNow) {
        return approveInternal(context, id, explicitNow, false);
    }

    Map<String, Object> approveInternal(
            AccessContext context,
            UUID id,
            Instant explicitNow,
            boolean quickPurchaseBypassSelfApproval) {
        PurchaseOrder po = requirePoForUpdate(id);
        PurchaseOrderStatus from = po.getStatus();
        PurchaseOrderTransitions.require(from, PurchaseOrderStatus.APPROVED);

        if (quickPurchaseBypassSelfApproval) {
            if (!context.isOwner()) {
                context.requireGlobal(Permission.PO_APPROVE);
            }
        } else {
            boolean requirePoApproval =
                    settingService.get(SettingKey.PROCUREMENT_REQUIRE_PO_APPROVAL, Boolean.class);
            PoApprovalPolicy.assertCanApprove(context, po.getCreatedBy(), requirePoApproval);
        }

        // Ensure supplier, destination, and all variants remain active at approval time.
        Supplier supplier = supplierService.requireSupplier(po.getSupplierId());
        Location destination =
                locationRepository
                        .findById(po.getDestinationLocationId())
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));
        List<PurchaseOrderLine> lines = lineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(id);
        List<PurchaseOrderValidator.LineInput> lineInputs = new ArrayList<>(lines.size());
        for (PurchaseOrderLine line : lines) {
            ProductVariant variant =
                    variantRepository
                            .findById(line.getVariantId())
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
            lineInputs.add(
                    new PurchaseOrderValidator.LineInput(
                            variant.getId(),
                            variant.isActive() && product.isActive(),
                            line.getQuantityOrdered(),
                            line.getUnitCost()));
        }
        PurchaseOrderValidator.validateDraft(
                supplier.isActive(), destination.isActive(), lineInputs);

        Instant now = explicitNow != null ? explicitNow : Instant.now(clock);
        po.markApproved(context.getUserId(), now);
        purchaseOrderRepository.save(po);

        historyRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        from,
                        PurchaseOrderStatus.APPROVED,
                        context.getUserId(),
                        null,
                        "Approved",
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_APPROVED, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(po.getDestinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .changed("status", from.name(), PurchaseOrderStatus.APPROVED.name())
                        .added("poNumber", po.getPoNumber())
                        .build());

        return buildDetailDto(po, ProcurementVisibility.canSeePurchaseMoney(context), List.of());
    }

    /** Marks an approved purchase order as sent via WHATSAPP, CALL, or OTHER. */
    @Transactional
    public Map<String, Object> markSent(
            AccessContext context,
            UUID id,
            PurchaseOrder.SentVia via,
            String note,
            Instant explicitNow) {
        if (!context.can(Permission.PO_CREATE) && !context.can(Permission.PO_APPROVE)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to mark a PO as sent.");
        }
        if (via == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED,
                    "Sent channel (WHATSAPP, CALL, or OTHER) is required.");
        }
        SupplierPaymentRules.rejectCardNumberInText(note);

        PurchaseOrder po = requirePoForUpdate(id);
        PurchaseOrderStatus from = po.getStatus();
        PurchaseOrderTransitions.require(from, PurchaseOrderStatus.SENT);

        Instant now = explicitNow != null ? explicitNow : Instant.now(clock);
        po.markSent(via, now);
        purchaseOrderRepository.save(po);

        historyRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        from,
                        PurchaseOrderStatus.SENT,
                        context.getUserId(),
                        via.name(),
                        ProcurementFormatting.trimToNull(note),
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_MARKED_SENT, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(po.getDestinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .changed("status", from.name(), PurchaseOrderStatus.SENT.name())
                        .added("sentVia", via.name())
                        .added("poNumber", po.getPoNumber())
                        .build());

        return buildDetailDto(po, ProcurementVisibility.canSeePurchaseMoney(context), List.of());
    }

    /** Cancels a purchase order before any receipt is recorded. */
    @Transactional
    public Map<String, Object> cancel(
            AccessContext context, UUID id, String reason, String note, Instant explicitNow) {
        PurchaseOrder po = requirePoForUpdate(id);
        PurchaseOrderStatus from = po.getStatus();
        PurchaseOrderTransitions.require(from, PurchaseOrderStatus.CANCELLED);

        if (from == PurchaseOrderStatus.DRAFT) {
            if (!context.can(Permission.PO_CREATE) && !context.can(Permission.PO_APPROVE)) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "You do not have permission to cancel this draft PO.");
            }
        } else {
            context.requireGlobal(Permission.PO_APPROVE);
        }

        String trimmedReason = ProcurementFormatting.trimToNull(reason);
        if (trimmedReason == null) {
            throw new ProcurementRuleException(
                    ErrorCodes.REASON_REQUIRED, 422, "A cancellation reason is required.");
        }
        SupplierPaymentRules.rejectCardNumberInText(trimmedReason);
        SupplierPaymentRules.rejectCardNumberInText(note);

        Instant now = explicitNow != null ? explicitNow : Instant.now(clock);
        String trimmedNote = ProcurementFormatting.trimToNull(note);
        String closedNote =
                trimmedNote == null ? trimmedReason : trimmedReason + " — " + trimmedNote;
        po.markCancelled(closedNote, now);
        purchaseOrderRepository.save(po);

        historyRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        from,
                        PurchaseOrderStatus.CANCELLED,
                        context.getUserId(),
                        trimmedReason,
                        trimmedNote,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_CANCELLED, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(po.getDestinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .changed("status", from.name(), PurchaseOrderStatus.CANCELLED.name())
                        .added("reason", trimmedReason)
                        .added("poNumber", po.getPoNumber())
                        .build());

        return buildDetailDto(po, ProcurementVisibility.canSeePurchaseMoney(context), List.of());
    }

    /** Closes a partially received purchase order short with a required note. */
    @Transactional
    public Map<String, Object> closeShort(
            AccessContext context, UUID id, String note, Instant explicitNow) {
        context.requireGlobal(Permission.PO_APPROVE);

        PurchaseOrder po = requirePoForUpdate(id);
        PurchaseOrderStatus from = po.getStatus();
        PurchaseOrderTransitions.require(from, PurchaseOrderStatus.CLOSED_SHORT);

        String trimmedNote = ProcurementFormatting.trimToNull(note);
        if (trimmedNote == null) {
            throw new ProcurementRuleException(
                    ErrorCodes.REASON_REQUIRED,
                    422,
                    "A note is required when closing a purchase order short.");
        }
        SupplierPaymentRules.rejectCardNumberInText(trimmedNote);

        Instant now = explicitNow != null ? explicitNow : Instant.now(clock);
        po.markClosedShort(trimmedNote, now);
        purchaseOrderRepository.save(po);

        historyRepository.save(
                new PurchaseOrderStatusHistory(
                        UUID.randomUUID(),
                        po.getId(),
                        from,
                        PurchaseOrderStatus.CLOSED_SHORT,
                        context.getUserId(),
                        "CLOSED_SHORT",
                        trimmedNote,
                        now));

        auditService.record(
                new AuditEvent.Builder(AuditAction.PO_CLOSED_SHORT, "purchase_orders")
                        .entityId(po.getId())
                        .locationId(po.getDestinationLocationId())
                        .actor(context.getUserId(), context.getUsername())
                        .changed("status", from.name(), PurchaseOrderStatus.CLOSED_SHORT.name())
                        .added("poNumber", po.getPoNumber())
                        .added("note", trimmedNote)
                        .build());

        return buildDetailDto(po, ProcurementVisibility.canSeePurchaseMoney(context), List.of());
    }

    /** Builds a WhatsApp and call message payload for a non-cancelled purchase order. */
    @Transactional(readOnly = true)
    public Map<String, Object> buildMessage(
            AccessContext context, UUID id, boolean includePricesRequested) {
        if (!context.can(Permission.SUPPLIER_VIEW)
                && !context.can(Permission.PO_CREATE)
                && !context.can(Permission.PO_APPROVE)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to view purchase order messages.");
        }
        PurchaseOrder po = requirePo(id);
        if (po.getStatus() == PurchaseOrderStatus.CANCELLED) {
            throw new ProcurementRuleException(
                    ErrorCodes.INVALID_TRANSITION,
                    409,
                    "Cannot generate a message for a cancelled purchase order.");
        }

        Supplier supplier = supplierService.requireSupplier(po.getSupplierId());
        List<PurchaseOrderLine> lines = lineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(id);
        boolean canSeeMoney = ProcurementVisibility.canSeePurchaseMoney(context);
        boolean includePrices = includePricesRequested && canSeeMoney;

        List<PurchaseMessageBuilder.MessageLine> msgLines = new ArrayList<>(lines.size());
        for (PurchaseOrderLine line : lines) {
            msgLines.add(
                    new PurchaseMessageBuilder.MessageLine(
                            line.getProductNameSnapshot(),
                            ProcurementFormatting.variantLabel(
                                    line.getColorSnapshot(), line.getSizeSnapshot(), null),
                            line.getSkuSnapshot(),
                            line.getQuantityOrdered(),
                            includePrices ? line.getUnitCost() : null));
        }

        ContactLinks baseLinks =
                ContactLinks.build(supplier.getPhone(), supplier.getWhatsappNumber());
        String businessName = settingService.get(SettingKey.BUSINESS_NAME, String.class);
        PurchaseMessageBuilder.BuiltMessage built =
                PurchaseMessageBuilder.build(
                        supplier.getContactName(),
                        businessName,
                        po.getPoNumber(),
                        msgLines,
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

    PurchaseOrder requirePo(UUID id) {
        return purchaseOrderRepository
                .findById(id)
                .orElseThrow(() -> new NotFoundException("The requested record was not found."));
    }

    PurchaseOrder requirePoForUpdate(UUID id) {
        return purchaseOrderRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException("The requested record was not found."));
    }

    Map<String, Object> buildDetailDto(
            PurchaseOrder po, boolean canSeeMoney, List<String> warnings) {
        Supplier supplier = supplierRepository.findById(po.getSupplierId()).orElse(null);
        Location location = locationRepository.findById(po.getDestinationLocationId()).orElse(null);
        List<PurchaseOrderLine> lines =
                lineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(po.getId());
        List<UUID> lineIds = lines.stream().map(PurchaseOrderLine::getId).toList();
        Map<UUID, Integer> receivedByLine = sumReceivedByLine(lineIds);
        List<PurchaseOrderStatusHistory> history =
                historyRepository.findByPurchaseOrderIdOrderByCreatedAtAsc(po.getId());

        Set<UUID> userIds = new LinkedHashSet<>();
        userIds.add(po.getCreatedBy());
        if (po.getApprovedBy() != null) {
            userIds.add(po.getApprovedBy());
        }
        for (PurchaseOrderStatusHistory h : history) {
            userIds.add(h.getChangedBy());
        }
        Map<UUID, String> usernames = new LinkedHashMap<>();
        for (AppUser u : userRepository.findAllById(userIds)) {
            usernames.put(u.getId(), u.getUsername());
        }

        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", po.getId());
        dto.put("poNumber", po.getPoNumber());
        dto.put("supplierId", po.getSupplierId());
        dto.put("supplierName", supplier != null ? supplier.getName() : null);
        dto.put("destinationLocationId", po.getDestinationLocationId());
        dto.put("destinationLocationCode", location != null ? location.getCode() : null);
        dto.put("destinationLocationName", location != null ? location.getName() : null);
        dto.put("status", po.getStatus().name());
        dto.put("isEditable", po.getStatus().isEditable());
        dto.put("isReceivable", po.getStatus().isReceivable());
        dto.put("isCancellable", po.getStatus().isCancellable());
        dto.put("isTerminal", po.getStatus().isTerminal());
        dto.put("note", po.getNote());
        dto.put("expectedDate", po.getExpectedDate());
        dto.put("source", po.getSource().name());
        dto.put("createdBy", po.getCreatedBy());
        dto.put("createdByUsername", usernames.get(po.getCreatedBy()));
        dto.put("createdAt", po.getCreatedAt());
        dto.put("updatedAt", po.getUpdatedAt());
        dto.put("approvedBy", po.getApprovedBy());
        dto.put(
                "approvedByUsername",
                po.getApprovedBy() == null ? null : usernames.get(po.getApprovedBy()));
        dto.put("approvedAt", po.getApprovedAt());
        dto.put("sentAt", po.getSentAt());
        dto.put("sentVia", po.getSentVia() == null ? null : po.getSentVia().name());
        dto.put("closedAt", po.getClosedAt());
        dto.put("closedNote", po.getClosedNote());

        int totalOrdered = 0;
        int totalReceived = 0;
        int totalOutstanding = 0;
        Money totalAmount = Money.ZERO;
        List<Map<String, Object>> lineDtos = new ArrayList<>(lines.size());
        for (PurchaseOrderLine line : lines) {
            int ordered = line.getQuantityOrdered();
            int received = receivedByLine.getOrDefault(line.getId(), 0);
            int outstanding = Math.max(0, ordered - received);
            totalOrdered += ordered;
            totalReceived += received;
            totalOutstanding += outstanding;

            Map<String, Object> lineDto = new LinkedHashMap<>();
            lineDto.put("id", line.getId());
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
            lineDto.put("quantityOrdered", ordered);
            lineDto.put("quantityReceived", received);
            lineDto.put("quantityOutstanding", outstanding);
            if (canSeeMoney) {
                Money unitCost = Money.of(line.getUnitCost());
                Money lineTotal = ReceiptValuation.lineValue(ordered, unitCost.amount());
                totalAmount = totalAmount.plus(lineTotal);
                lineDto.put("unitCost", unitCost.amount());
                lineDto.put("lineTotal", lineTotal.amount());
            }
            lineDtos.add(lineDto);
        }

        dto.put("lines", lineDtos);
        dto.put("totalQuantityOrdered", totalOrdered);
        dto.put("totalQuantityReceived", totalReceived);
        dto.put("totalQuantityOutstanding", totalOutstanding);
        if (canSeeMoney) {
            dto.put("totalAmount", totalAmount.amount());
        }

        List<Map<String, Object>> historyDtos = new ArrayList<>(history.size());
        for (PurchaseOrderStatusHistory h : history) {
            Map<String, Object> hDto = new LinkedHashMap<>();
            hDto.put("id", h.getId());
            hDto.put("fromStatus", h.getFromStatus() == null ? null : h.getFromStatus().name());
            hDto.put("toStatus", h.getToStatus().name());
            hDto.put("changedBy", h.getChangedBy());
            hDto.put("changedByUsername", usernames.get(h.getChangedBy()));
            hDto.put("reason", h.getReason());
            hDto.put("note", h.getNote());
            hDto.put("createdAt", h.getCreatedAt());
            historyDtos.add(hDto);
        }
        dto.put("statusHistory", historyDtos);
        if (warnings != null && !warnings.isEmpty()) {
            dto.put("warnings", warnings);
        }
        return dto;
    }

    private Map<String, Object> toSummaryDto(
            PurchaseOrder po,
            Supplier supplier,
            Location location,
            List<PurchaseOrderLine> lines,
            Map<UUID, Integer> receivedByLine,
            boolean canSeeMoney) {
        int totalOrdered = 0;
        int totalReceived = 0;
        int totalOutstanding = 0;
        Money totalAmount = Money.ZERO;
        for (PurchaseOrderLine line : lines) {
            int ordered = line.getQuantityOrdered();
            int received = receivedByLine.getOrDefault(line.getId(), 0);
            totalOrdered += ordered;
            totalReceived += received;
            totalOutstanding += Math.max(0, ordered - received);
            if (canSeeMoney) {
                totalAmount =
                        totalAmount.plus(ReceiptValuation.lineValue(ordered, line.getUnitCost()));
            }
        }

        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", po.getId());
        dto.put("poNumber", po.getPoNumber());
        dto.put("supplierId", po.getSupplierId());
        dto.put("supplierName", supplier != null ? supplier.getName() : null);
        dto.put("destinationLocationId", po.getDestinationLocationId());
        dto.put("destinationLocationCode", location != null ? location.getCode() : null);
        dto.put("destinationLocationName", location != null ? location.getName() : null);
        dto.put("status", po.getStatus().name());
        dto.put("expectedDate", po.getExpectedDate());
        dto.put("source", po.getSource().name());
        dto.put("lineCount", lines.size());
        dto.put("totalQuantityOrdered", totalOrdered);
        dto.put("totalQuantityReceived", totalReceived);
        dto.put("totalQuantityOutstanding", totalOutstanding);
        if (canSeeMoney) {
            dto.put("totalAmount", totalAmount.amount());
        }
        dto.put("createdAt", po.getCreatedAt());
        dto.put("approvedAt", po.getApprovedAt());
        dto.put("sentAt", po.getSentAt());
        return dto;
    }

    private ResolvedLines resolveAndValidateLines(
            Supplier supplier,
            Location destination,
            List<PoLineInput> rawLines,
            boolean canSeeMoney) {
        if (rawLines == null || rawLines.isEmpty()) {
            PurchaseOrderValidator.validateDraft(
                    supplier.isActive(), destination.isActive(), List.of());
        }

        List<PreparedLine> prepared = new ArrayList<>(rawLines.size());
        List<PurchaseOrderValidator.LineInput> validatorInputs = new ArrayList<>(rawLines.size());
        List<String> warnings = new ArrayList<>();

        for (PoLineInput item : rawLines) {
            if (item == null || item.variantId() == null) {
                validatorInputs.add(new PurchaseOrderValidator.LineInput(null, false, 0, null));
                continue;
            }
            if (!canSeeMoney && item.unitCost() != null) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN,
                        "You do not have permission to specify purchase prices.");
            }

            ProductVariant variant =
                    variantRepository
                            .findById(item.variantId())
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
            String primaryBarcode =
                    barcodeRepository
                            .findFirstByVariantIdAndKind(
                                    variant.getId(), VariantBarcode.Kind.PRIMARY)
                            .map(VariantBarcode::getBarcode)
                            .orElse(null);

            BigDecimal effectiveCost;
            if (item.unitCost() != null) {
                effectiveCost =
                        item.unitCost().signum() < 0
                                ? item.unitCost()
                                : Money.of(item.unitCost()).amount();
            } else {
                BigDecimal suggested =
                        supplierService.suggestUnitCost(supplier.getId(), variant.getId());
                if (suggested == null) {
                    effectiveCost = BigDecimal.ZERO.setScale(2);
                    warnings.add(
                            "No historical or agreed cost found for "
                                    + variant.getSku()
                                    + "; defaulted unit cost to 0.00.");
                } else {
                    effectiveCost = Money.of(suggested).amount();
                }
            }

            boolean variantActive = variant.isActive() && product.isActive();
            validatorInputs.add(
                    new PurchaseOrderValidator.LineInput(
                            variant.getId(), variantActive, item.quantity(), effectiveCost));
            prepared.add(
                    new PreparedLine(
                            variant.getId(),
                            product.getName(),
                            variant.getSku(),
                            primaryBarcode,
                            variant.getColor(),
                            variant.getSize(),
                            item.quantity(),
                            effectiveCost));
        }

        PurchaseOrderValidator.validateDraft(
                supplier.isActive(), destination.isActive(), validatorInputs);

        return new ResolvedLines(prepared, warnings);
    }

    private void persistLines(UUID poId, List<PreparedLine> lines) {
        int order = 0;
        for (PreparedLine line : lines) {
            lineRepository.save(
                    new PurchaseOrderLine(
                            UUID.randomUUID(),
                            poId,
                            line.variantId(),
                            line.productName(),
                            line.sku(),
                            line.barcode(),
                            line.color(),
                            line.size(),
                            line.quantity(),
                            line.unitCost(),
                            order++));
        }
    }

    private Map<UUID, Integer> sumReceivedByLine(List<UUID> lineIds) {
        if (lineIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Integer> sums = new LinkedHashMap<>();
        for (GoodsReceiptLine grnLine :
                goodsReceiptLineRepository.findByPurchaseOrderLineIdIn(lineIds)) {
            sums.merge(grnLine.getPurchaseOrderLineId(), grnLine.getQuantity(), Integer::sum);
        }
        return sums;
    }

    private Map<UUID, Supplier> loadSuppliers(List<PurchaseOrder> orders) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (PurchaseOrder po : orders) {
            ids.add(po.getSupplierId());
        }
        Map<UUID, Supplier> map = new LinkedHashMap<>();
        for (Supplier s : supplierRepository.findAllById(ids)) {
            map.put(s.getId(), s);
        }
        return map;
    }

    private Map<UUID, Location> loadLocations(List<PurchaseOrder> orders) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (PurchaseOrder po : orders) {
            ids.add(po.getDestinationLocationId());
        }
        Map<UUID, Location> map = new LinkedHashMap<>();
        for (Location l : locationRepository.findAllById(ids)) {
            map.put(l.getId(), l);
        }
        return map;
    }

    private static boolean matchesSearch(
            PurchaseOrder po, Supplier supplier, List<PurchaseOrderLine> lines, String needle) {
        if (po.getPoNumber().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        if (supplier != null && supplier.getName().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        for (PurchaseOrderLine line : lines) {
            if (line.getProductNameSnapshot().toLowerCase(Locale.ROOT).contains(needle)
                    || line.getSkuSnapshot().toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    public record SavePoInput(
            UUID supplierId,
            UUID destinationLocationId,
            LocalDate expectedDate,
            String note,
            PurchaseOrder.Source source,
            List<PoLineInput> lines,
            String demoKey) {}

    public record PoLineInput(UUID variantId, int quantity, BigDecimal unitCost) {}

    private record PreparedLine(
            UUID variantId,
            String productName,
            String sku,
            String barcode,
            String color,
            String size,
            int quantity,
            BigDecimal unitCost) {}

    private record ResolvedLines(List<PreparedLine> lines, List<String> warnings) {}
}
