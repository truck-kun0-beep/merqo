package com.merqo.procurement;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.error.ValidationException;
import com.merqo.common.money.Money;
import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.domain.OpeningBalanceRules;
import com.merqo.procurement.domain.PayableAging;
import com.merqo.procurement.domain.ProcurementVisibility;
import com.merqo.procurement.domain.SupplierBalance;
import com.merqo.procurement.domain.SupplierPaymentMethod;
import com.merqo.procurement.domain.SupplierPaymentRules;
import com.merqo.procurement.persistence.GoodsReceipt;
import com.merqo.procurement.persistence.GoodsReceiptRepository;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierLedgerEntry;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.tenancy.NumberService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Application service for the append-only supplier financial ledger, payments, adjustments,
 * owner-only opening balances, derived balances, and FIFO payables aging.
 *
 * <p>Responsibility: enforce {@code canSeeLedger} (owner or {@code SUPPLIER_PAYMENT_RECORD}),
 * validate payments/adjustments/opening balances via pure Java domain rules, serialize concurrent
 * writes per supplier, guarantee idempotency, and derive balances and aging buckets dynamically
 * without storing derived totals.
 *
 * <p>OOP concept: <b>Domain Policy Delegation &amp; Derived State</b> — all financial rules and
 * FIFO aging calculations live in {@link SupplierPaymentRules}, {@link OpeningBalanceRules}, {@link
 * SupplierBalance}, and {@link PayableAging}.
 */
@Service
public class SupplierLedgerService {

    private final SupplierRepository supplierRepository;
    private final SupplierLedgerEntryRepository ledgerEntryRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final GoodsReceiptRepository goodsReceiptRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;
    private final NumberService numberService;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public SupplierLedgerService(
            SupplierRepository supplierRepository,
            SupplierLedgerEntryRepository ledgerEntryRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            GoodsReceiptRepository goodsReceiptRepository,
            AppUserRepository userRepository,
            AuditService auditService,
            NumberService numberService,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.supplierRepository = supplierRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.goodsReceiptRepository = goodsReceiptRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.numberService = numberService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Records a supplier payment with idempotency and duplicate-reference protection. */
    public LedgerWriteOutcome recordPayment(
            AccessContext context, UUID supplierId, PaymentInput input, String idempotencyKey) {
        return recordPaymentInternal(context, supplierId, input, idempotencyKey, null, null);
    }

    /** Internal payment recording allowing explicit timestamp and demo key for demo seeding. */
    public LedgerWriteOutcome recordPaymentInternal(
            AccessContext context,
            UUID supplierId,
            PaymentInput input,
            String idempotencyKey,
            Instant explicitNow,
            String demoKey) {
        requireLedgerAccess(context);
        String trimmedKey = requireIdempotencyKey(idempotencyKey);
        if (input == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Payment payload is required.");
        }

        String trimmedNote = ProcurementFormatting.trimToNull(input.note());
        String rawRef = ProcurementFormatting.trimToNull(input.reference());
        // Pre-validate card numbers and basic fields before locking.
        SupplierPaymentRules.rejectCardNumberInText(rawRef);
        SupplierPaymentRules.rejectCardNumberInText(trimmedNote);
        if (input.method() == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Payment method is required.");
        }
        if (input.amount() == null || input.amount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Payment amount must be greater than zero.");
        }

        String requestHash =
                ProcurementFormatting.sha256Hex(
                        "PAYMENT|"
                                + supplierId
                                + "|"
                                + input.method().name()
                                + "|"
                                + formatDecimal(input.amount())
                                + "|"
                                + (rawRef == null ? "" : rawRef.toUpperCase(Locale.ROOT))
                                + "|"
                                + (trimmedNote == null ? "" : trimmedNote)
                                + "|"
                                + (input.purchaseOrderId() == null ? "" : input.purchaseOrderId()));

        try {
            return transactionTemplate.execute(
                    status ->
                            executePaymentInTx(
                                    context,
                                    supplierId,
                                    input,
                                    trimmedNote,
                                    trimmedKey,
                                    requestHash,
                                    explicitNow,
                                    demoKey));
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, "ux_supplier_ledger_supplier_idempotency")) {
                SupplierLedgerEntry winner =
                        ledgerEntryRepository
                                .findBySupplierIdAndIdempotencyKey(supplierId, trimmedKey)
                                .orElseThrow(() -> ex);
                return replayLedgerEntry(supplierId, winner, requestHash);
            }
            if (hasConstraint(ex, "ux_supplier_ledger_payment_ref")) {
                throw new ConflictException(
                        ErrorCodes.DUPLICATE_REFERENCE,
                        "A payment with this method and reference has already been recorded for this supplier.");
            }
            throw ex;
        }
    }

    /** Records a debit or credit ledger adjustment with idempotency. */
    public LedgerWriteOutcome recordAdjustment(
            AccessContext context, UUID supplierId, AdjustmentInput input, String idempotencyKey) {
        return recordAdjustmentInternal(context, supplierId, input, idempotencyKey, null, null);
    }

    /** Internal adjustment recording allowing explicit timestamp and demo key for demo seeding. */
    public LedgerWriteOutcome recordAdjustmentInternal(
            AccessContext context,
            UUID supplierId,
            AdjustmentInput input,
            String idempotencyKey,
            Instant explicitNow,
            String demoKey) {
        requireLedgerAccess(context);
        String trimmedKey = requireIdempotencyKey(idempotencyKey);
        if (input == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Adjustment payload is required.");
        }

        LedgerEntryType entryType = parseAdjustmentDirection(input.direction());
        String trimmedNote = ProcurementFormatting.trimToNull(input.note());
        Money amount =
                SupplierPaymentRules.validateAdjustment(entryType, input.amount(), trimmedNote);

        String requestHash =
                ProcurementFormatting.sha256Hex(
                        "ADJUSTMENT|"
                                + supplierId
                                + "|"
                                + entryType.name()
                                + "|"
                                + amount.amount().toPlainString()
                                + "|"
                                + trimmedNote);

        try {
            return transactionTemplate.execute(
                    status ->
                            executeAdjustmentInTx(
                                    context,
                                    supplierId,
                                    entryType,
                                    amount,
                                    trimmedNote,
                                    trimmedKey,
                                    requestHash,
                                    explicitNow,
                                    demoKey));
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, "ux_supplier_ledger_supplier_idempotency")) {
                SupplierLedgerEntry winner =
                        ledgerEntryRepository
                                .findBySupplierIdAndIdempotencyKey(supplierId, trimmedKey)
                                .orElseThrow(() -> ex);
                return replayLedgerEntry(supplierId, winner, requestHash);
            }
            throw ex;
        }
    }

    /** Records an owner-only opening payable or opening advance once on an empty ledger. */
    public Map<String, Object> recordOpeningBalance(
            AccessContext context, UUID supplierId, OpeningBalanceInput input) {
        return recordOpeningBalanceInternal(context, supplierId, input, null, null);
    }

    /** Internal opening balance entry point allowing explicit timestamp and demo key. */
    public Map<String, Object> recordOpeningBalanceInternal(
            AccessContext context,
            UUID supplierId,
            OpeningBalanceInput input,
            Instant explicitNow,
            String demoKey) {
        if (!context.isOwner()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Only the owner can record a supplier opening balance.");
        }
        if (input == null) {
            throw new ValidationException(
                    ErrorCodes.VALIDATION_FAILED, "Opening balance payload is required.");
        }

        LedgerEntryType entryType = parseOpeningType(input.type());
        String trimmedNote = ProcurementFormatting.trimToNull(input.note());

        try {
            return transactionTemplate.execute(
                    status -> {
                        supplierRepository
                                .findByIdForUpdate(supplierId)
                                .orElseThrow(
                                        () ->
                                                new NotFoundException(
                                                        "The requested record was not found."));
                        long existingCount = ledgerEntryRepository.countBySupplierId(supplierId);
                        Money amount =
                                OpeningBalanceRules.validate(
                                        context.isOwner(),
                                        existingCount,
                                        entryType,
                                        input.amount(),
                                        trimmedNote);

                        Instant effectiveNow =
                                explicitNow != null ? explicitNow : Instant.now(clock);
                        LocalDate entryDate =
                                effectiveNow.atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
                        String entryNumber =
                                ProcurementFormatting.humanNumber(
                                        "LED",
                                        numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER));

                        SupplierLedgerEntry entry =
                                new SupplierLedgerEntry(
                                        UUID.randomUUID(),
                                        entryNumber,
                                        supplierId,
                                        entryType,
                                        amount.amount(),
                                        entryDate,
                                        null,
                                        null,
                                        null,
                                        null,
                                        trimmedNote,
                                        null,
                                        null,
                                        context.getUserId(),
                                        effectiveNow);
                        if (demoKey != null && !demoKey.isBlank()) {
                            entry.setDemoKey(demoKey.trim());
                        }
                        ledgerEntryRepository.saveAndFlush(entry);

                        auditService.record(
                                new AuditEvent.Builder(
                                                AuditAction.SUPPLIER_OPENING_BALANCE_RECORDED,
                                                "supplier_ledger_entries")
                                        .entityId(entry.getId())
                                        .actor(context.getUserId(), context.getUsername())
                                        .added("entryNumber", entry.getEntryNumber())
                                        .added("supplierId", supplierId)
                                        .added("entryType", entryType.name())
                                        .added("amount", amount.amount())
                                        .added("entryDate", entryDate.toString())
                                        .build());

                        return buildSingleEntryResponse(supplierId, entry);
                    });
        } catch (DataIntegrityViolationException ex) {
            if (hasConstraint(ex, "ux_supplier_ledger_opening_balance")) {
                throw new ConflictException(
                        ErrorCodes.OPENING_BALANCE_NOT_ALLOWED,
                        "Opening balance can only be recorded once per supplier.");
            }
            throw ex;
        }
    }

    /**
     * Returns a supplier's ledger entries newest first with running balance and current balance.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getLedger(AccessContext context, UUID supplierId) {
        requireLedgerAccess(context);
        Supplier supplier =
                supplierRepository
                        .findById(supplierId)
                        .orElseThrow(
                                () -> new NotFoundException("The requested record was not found."));

        List<SupplierLedgerEntry> chronological =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        List<Map<String, Object>> entryDtos = toLedgerDtosNewestFirst(chronological);

        SupplierBalance balance = computeBalance(chronological);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("supplierId", supplier.getId());
        response.put("supplierName", supplier.getName());
        response.put("paymentTermsDays", supplier.getPaymentTermsDays());
        response.put("currentBalance", balance.netBalance().amount());
        response.put("payable", balance.payable().amount());
        response.put("advance", balance.advance().amount());
        response.put("entries", entryDtos);
        return response;
    }

    /**
     * Returns derived payables, advances, oldest unpaid bill dates, and 4-bucket FIFO aging per
     * supplier plus company totals.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> getPayables(AccessContext context, boolean overdueOnly, String q) {
        requireLedgerAccess(context);

        List<Supplier> suppliers = supplierRepository.findAllOrderedByName();
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        List<Supplier> matching = new ArrayList<>();
        for (Supplier s : suppliers) {
            if (!needle.isEmpty() && !matchesQuery(s, needle)) {
                continue;
            }
            matching.add(s);
        }

        LocalDate todayDhaka =
                Instant.now(clock).atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
        if (matching.isEmpty()) {
            return emptyPayablesResponse(todayDhaka);
        }

        List<UUID> supplierIds = matching.stream().map(Supplier::getId).toList();
        Map<UUID, List<PayableAging.LedgerItem>> itemsBySupplier = new LinkedHashMap<>();
        for (SupplierLedgerEntry entry : ledgerEntryRepository.findBySupplierIdIn(supplierIds)) {
            itemsBySupplier
                    .computeIfAbsent(entry.getSupplierId(), k -> new ArrayList<>())
                    .add(
                            new PayableAging.LedgerItem(
                                    entry.getId(),
                                    entry.getEntryNumber(),
                                    entry.getEntryType(),
                                    entry.getAmount(),
                                    entry.getEntryDate(),
                                    entry.getCreatedAt()));
        }

        Money totalPayable = Money.ZERO;
        Money totalAdvance = Money.ZERO;
        Money totalOverdue = Money.ZERO;
        Money totalNotDue = Money.ZERO;
        Money totalOverdue1To30 = Money.ZERO;
        Money totalOverdue31To60 = Money.ZERO;
        Money totalOverdue61Plus = Money.ZERO;
        int overdueSupplierCount = 0;

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Supplier supplier : matching) {
            List<PayableAging.LedgerItem> items =
                    itemsBySupplier.getOrDefault(supplier.getId(), List.of());
            PayableAging.AgingSummary aging =
                    PayableAging.calculate(items, supplier.getPaymentTermsDays(), todayDhaka);
            boolean hasBalance =
                    !aging.totalPayable().isZero() || !aging.unappliedAdvance().isZero();
            boolean hasOverdue = !aging.totalOverdue().isZero();

            if (!hasBalance) {
                continue;
            }
            if (overdueOnly && !hasOverdue) {
                continue;
            }

            if (hasOverdue) {
                overdueSupplierCount++;
            }

            totalPayable = totalPayable.plus(aging.totalPayable());
            totalAdvance = totalAdvance.plus(aging.unappliedAdvance());
            totalOverdue = totalOverdue.plus(aging.totalOverdue());
            totalNotDue = totalNotDue.plus(aging.notDue());
            totalOverdue1To30 = totalOverdue1To30.plus(aging.overdue1To30());
            totalOverdue31To60 = totalOverdue31To60.plus(aging.overdue31To60());
            totalOverdue61Plus = totalOverdue61Plus.plus(aging.overdue61Plus());

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("supplierId", supplier.getId());
            row.put("supplierName", supplier.getName());
            row.put("isActive", supplier.isActive());
            row.put("paymentTermsDays", supplier.getPaymentTermsDays());
            row.put("payable", aging.totalPayable().amount());
            row.put("advance", aging.unappliedAdvance().amount());
            row.put("netBalance", aging.netBalance().amount());
            row.put("oldestUnpaidBillDate", aging.oldestUnpaidBillDate());
            row.put("overdue", aging.totalOverdue().amount());
            row.put("notDue", aging.notDue().amount());
            row.put("overdue1To30", aging.overdue1To30().amount());
            row.put("overdue31To60", aging.overdue31To60().amount());
            row.put("overdue61Plus", aging.overdue61Plus().amount());
            rows.add(row);
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("payable", totalPayable.amount());
        totals.put("advance", totalAdvance.amount());
        totals.put("netBalance", totalPayable.minus(totalAdvance).amount());
        totals.put("overdue", totalOverdue.amount());
        totals.put("notDue", totalNotDue.amount());
        totals.put("overdue1To30", totalOverdue1To30.amount());
        totals.put("overdue31To60", totalOverdue31To60.amount());
        totals.put("overdue61Plus", totalOverdue61Plus.amount());
        totals.put("supplierCount", rows.size());
        totals.put("overdueSupplierCount", overdueSupplierCount);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("asOfDate", todayDhaka);
        result.put("totals", totals);
        result.put("suppliers", rows);
        return result;
    }

    /** Counts how many active or inactive suppliers currently have overdue unpaid bills. */
    @Transactional(readOnly = true)
    public long countOverdueSuppliers(AccessContext context) {
        if (!ProcurementVisibility.canSeeLedger(context)) {
            return 0;
        }
        LocalDate todayDhaka =
                Instant.now(clock).atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
        List<Supplier> suppliers = supplierRepository.findAllOrderedByName();
        if (suppliers.isEmpty()) {
            return 0;
        }
        List<UUID> supplierIds = suppliers.stream().map(Supplier::getId).toList();
        Map<UUID, List<PayableAging.LedgerItem>> itemsBySupplier = new LinkedHashMap<>();
        for (SupplierLedgerEntry entry : ledgerEntryRepository.findBySupplierIdIn(supplierIds)) {
            itemsBySupplier
                    .computeIfAbsent(entry.getSupplierId(), k -> new ArrayList<>())
                    .add(
                            new PayableAging.LedgerItem(
                                    entry.getId(),
                                    entry.getEntryNumber(),
                                    entry.getEntryType(),
                                    entry.getAmount(),
                                    entry.getEntryDate(),
                                    entry.getCreatedAt()));
        }
        long count = 0;
        for (Supplier supplier : suppliers) {
            PayableAging.AgingSummary aging =
                    PayableAging.calculate(
                            itemsBySupplier.getOrDefault(supplier.getId(), List.of()),
                            supplier.getPaymentTermsDays(),
                            todayDhaka);
            if (!aging.totalOverdue().isZero()) {
                count++;
            }
        }
        return count;
    }

    private LedgerWriteOutcome executePaymentInTx(
            AccessContext context,
            UUID supplierId,
            PaymentInput input,
            String trimmedNote,
            String idempotencyKey,
            String requestHash,
            Instant explicitNow,
            String demoKey) {
        supplierRepository
                .findByIdForUpdate(supplierId)
                .orElseThrow(() -> new NotFoundException("The requested record was not found."));

        Optional<SupplierLedgerEntry> existing =
                ledgerEntryRepository.findBySupplierIdAndIdempotencyKey(supplierId, idempotencyKey);
        if (existing.isPresent()) {
            return replayLedgerEntry(supplierId, existing.get(), requestHash);
        }

        if (input.purchaseOrderId() != null) {
            PurchaseOrder po =
                    purchaseOrderRepository
                            .findById(input.purchaseOrderId())
                            .orElseThrow(
                                    () ->
                                            new NotFoundException(
                                                    "The requested record was not found."));
            if (!po.getSupplierId().equals(supplierId)) {
                throw new ValidationException(
                        ErrorCodes.VALIDATION_FAILED,
                        "Purchase order does not belong to this supplier.");
            }
        }

        SupplierBalance currentBalance =
                computeBalance(
                        ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(
                                supplierId));
        SupplierPaymentRules.ValidatedPayment validated =
                SupplierPaymentRules.validate(
                        input.method(),
                        input.amount(),
                        input.reference(),
                        trimmedNote,
                        currentBalance.payable());

        if (validated.normalizedReference() != null
                && ledgerEntryRepository.existsBySupplierIdAndEntryTypeAndMethodAndReference(
                        supplierId,
                        LedgerEntryType.PAYMENT,
                        validated.method(),
                        validated.normalizedReference())) {
            throw new ConflictException(
                    ErrorCodes.DUPLICATE_REFERENCE,
                    "A payment with this method and reference has already been recorded for this supplier.");
        }

        Instant effectiveNow = explicitNow != null ? explicitNow : Instant.now(clock);
        LocalDate entryDate = effectiveNow.atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
        String entryNumber =
                ProcurementFormatting.humanNumber(
                        "LED", numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER));

        SupplierLedgerEntry entry =
                new SupplierLedgerEntry(
                        UUID.randomUUID(),
                        entryNumber,
                        supplierId,
                        LedgerEntryType.PAYMENT,
                        validated.amount().amount(),
                        entryDate,
                        input.purchaseOrderId(),
                        null,
                        validated.method(),
                        validated.normalizedReference(),
                        trimmedNote,
                        idempotencyKey,
                        requestHash,
                        context.getUserId(),
                        effectiveNow);
        if (demoKey != null && !demoKey.isBlank()) {
            entry.setDemoKey(demoKey.trim());
        }
        ledgerEntryRepository.saveAndFlush(entry);

        auditService.record(
                new AuditEvent.Builder(
                                AuditAction.SUPPLIER_PAYMENT_RECORDED, "supplier_ledger_entries")
                        .entityId(entry.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("entryNumber", entry.getEntryNumber())
                        .added("supplierId", supplierId)
                        .added("amount", validated.amount().amount())
                        .added("method", validated.method().name())
                        .added("reference", validated.normalizedReference())
                        .added("createsAdvance", validated.createsAdvance())
                        .added("entryDate", entryDate.toString())
                        .build());

        return new LedgerWriteOutcome(buildSingleEntryResponse(supplierId, entry), true);
    }

    private LedgerWriteOutcome executeAdjustmentInTx(
            AccessContext context,
            UUID supplierId,
            LedgerEntryType entryType,
            Money amount,
            String trimmedNote,
            String idempotencyKey,
            String requestHash,
            Instant explicitNow,
            String demoKey) {
        supplierRepository
                .findByIdForUpdate(supplierId)
                .orElseThrow(() -> new NotFoundException("The requested record was not found."));

        Optional<SupplierLedgerEntry> existing =
                ledgerEntryRepository.findBySupplierIdAndIdempotencyKey(supplierId, idempotencyKey);
        if (existing.isPresent()) {
            return replayLedgerEntry(supplierId, existing.get(), requestHash);
        }

        Instant effectiveNow = explicitNow != null ? explicitNow : Instant.now(clock);
        LocalDate entryDate = effectiveNow.atZone(ProcurementFormatting.DHAKA_ZONE).toLocalDate();
        String entryNumber =
                ProcurementFormatting.humanNumber(
                        "LED", numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER));

        SupplierLedgerEntry entry =
                new SupplierLedgerEntry(
                        UUID.randomUUID(),
                        entryNumber,
                        supplierId,
                        entryType,
                        amount.amount(),
                        entryDate,
                        null,
                        null,
                        null,
                        null,
                        trimmedNote,
                        idempotencyKey,
                        requestHash,
                        context.getUserId(),
                        effectiveNow);
        if (demoKey != null && !demoKey.isBlank()) {
            entry.setDemoKey(demoKey.trim());
        }
        ledgerEntryRepository.saveAndFlush(entry);

        auditService.record(
                new AuditEvent.Builder(
                                AuditAction.SUPPLIER_ADJUSTMENT_RECORDED, "supplier_ledger_entries")
                        .entityId(entry.getId())
                        .actor(context.getUserId(), context.getUsername())
                        .added("entryNumber", entry.getEntryNumber())
                        .added("supplierId", supplierId)
                        .added("entryType", entryType.name())
                        .added("amount", amount.amount())
                        .added("entryDate", entryDate.toString())
                        .build());

        return new LedgerWriteOutcome(buildSingleEntryResponse(supplierId, entry), true);
    }

    private LedgerWriteOutcome replayLedgerEntry(
            UUID supplierId, SupplierLedgerEntry existing, String requestHash) {
        if (!requestHash.equals(existing.getRequestHash())) {
            throw new ConflictException(
                    ErrorCodes.IDEMPOTENCY_CONFLICT,
                    "This Idempotency-Key was already used with a different ledger request payload.");
        }
        return new LedgerWriteOutcome(buildSingleEntryResponse(supplierId, existing), false);
    }

    private Map<String, Object> buildSingleEntryResponse(
            UUID supplierId, SupplierLedgerEntry target) {
        List<SupplierLedgerEntry> chronological =
                ledgerEntryRepository.findBySupplierIdOrderByEntryDateAscCreatedAtAsc(supplierId);
        List<Map<String, Object>> dtos = toLedgerDtosNewestFirst(chronological);
        Map<String, Object> matched =
                dtos.stream()
                        .filter(m -> target.getId().equals(m.get("id")))
                        .findFirst()
                        .orElseGet(Map::of);
        SupplierBalance balance = computeBalance(chronological);
        Map<String, Object> result = new LinkedHashMap<>(matched);
        result.put("currentBalance", balance.netBalance().amount());
        result.put("payable", balance.payable().amount());
        result.put("advance", balance.advance().amount());
        return result;
    }

    private List<Map<String, Object>> toLedgerDtosNewestFirst(
            List<SupplierLedgerEntry> chronological) {
        if (chronological.isEmpty()) {
            return List.of();
        }
        Set<UUID> poIds = new LinkedHashSet<>();
        Set<UUID> receiptIds = new LinkedHashSet<>();
        Set<UUID> userIds = new LinkedHashSet<>();
        for (SupplierLedgerEntry e : chronological) {
            if (e.getPurchaseOrderId() != null) {
                poIds.add(e.getPurchaseOrderId());
            }
            if (e.getGoodsReceiptId() != null) {
                receiptIds.add(e.getGoodsReceiptId());
            }
            userIds.add(e.getCreatedBy());
        }

        Map<UUID, String> poNumbers = new LinkedHashMap<>();
        if (!poIds.isEmpty()) {
            for (PurchaseOrder po : purchaseOrderRepository.findAllById(poIds)) {
                poNumbers.put(po.getId(), po.getPoNumber());
            }
        }
        Map<UUID, String> receiptNumbers = new LinkedHashMap<>();
        if (!receiptIds.isEmpty()) {
            for (GoodsReceipt gr : goodsReceiptRepository.findAllById(receiptIds)) {
                receiptNumbers.put(gr.getId(), gr.getReceiptNumber());
            }
        }
        Map<UUID, String> usernames = new LinkedHashMap<>();
        for (AppUser u : userRepository.findAllById(userIds)) {
            usernames.put(u.getId(), u.getUsername());
        }

        Money running = Money.ZERO;
        List<Map<String, Object>> dtos = new ArrayList<>(chronological.size());
        for (SupplierLedgerEntry e : chronological) {
            Money signed = e.getEntryType().signedAmount(Money.of(e.getAmount()));
            running = running.plus(signed);
            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("id", e.getId());
            dto.put("entryNumber", e.getEntryNumber());
            dto.put("supplierId", e.getSupplierId());
            dto.put("entryType", e.getEntryType().name());
            dto.put("direction", e.getEntryType().getSign() > 0 ? "DEBIT" : "CREDIT");
            dto.put("amount", e.getAmount());
            dto.put("signedAmount", signed.amount());
            dto.put("runningBalance", running.amount());
            dto.put("entryDate", e.getEntryDate());
            dto.put("purchaseOrderId", e.getPurchaseOrderId());
            dto.put(
                    "poNumber",
                    e.getPurchaseOrderId() == null ? null : poNumbers.get(e.getPurchaseOrderId()));
            dto.put("goodsReceiptId", e.getGoodsReceiptId());
            dto.put(
                    "receiptNumber",
                    e.getGoodsReceiptId() == null
                            ? null
                            : receiptNumbers.get(e.getGoodsReceiptId()));
            dto.put("method", e.getMethod() == null ? null : e.getMethod().name());
            dto.put("reference", e.getReference());
            dto.put("note", e.getNote());
            dto.put("createdBy", e.getCreatedBy());
            dto.put("createdByUsername", usernames.get(e.getCreatedBy()));
            dto.put("createdAt", e.getCreatedAt());
            dtos.add(dto);
        }
        Collections.reverse(dtos);
        return dtos;
    }

    private static SupplierBalance computeBalance(List<SupplierLedgerEntry> entries) {
        List<SupplierBalance.Entry> domainEntries = new ArrayList<>(entries.size());
        for (SupplierLedgerEntry e : entries) {
            domainEntries.add(new SupplierBalance.Entry(e.getEntryType(), e.getAmount()));
        }
        return SupplierBalance.fromEntries(domainEntries);
    }

    private static Map<String, Object> emptyPayablesResponse(LocalDate asOfDate) {
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("payable", Money.ZERO.amount());
        totals.put("advance", Money.ZERO.amount());
        totals.put("netBalance", Money.ZERO.amount());
        totals.put("overdue", Money.ZERO.amount());
        totals.put("notDue", Money.ZERO.amount());
        totals.put("overdue1To30", Money.ZERO.amount());
        totals.put("overdue31To60", Money.ZERO.amount());
        totals.put("overdue61Plus", Money.ZERO.amount());
        totals.put("supplierCount", 0);
        totals.put("overdueSupplierCount", 0);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("asOfDate", asOfDate);
        result.put("totals", totals);
        result.put("suppliers", List.of());
        return result;
    }

    private static void requireLedgerAccess(AccessContext context) {
        if (!ProcurementVisibility.canSeeLedger(context)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "You do not have permission to access the supplier financial ledger.");
        }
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

    private static LedgerEntryType parseAdjustmentDirection(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "DEBIT", "ADJUSTMENT_DEBIT" -> LedgerEntryType.ADJUSTMENT_DEBIT;
            case "CREDIT", "ADJUSTMENT_CREDIT" -> LedgerEntryType.ADJUSTMENT_CREDIT;
            default ->
                    throw new ValidationException(
                            ErrorCodes.VALIDATION_FAILED,
                            "Adjustment direction must be DEBIT or CREDIT.");
        };
    }

    private static LedgerEntryType parseOpeningType(String raw) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "PAYABLE", "OPENING_PAYABLE" -> LedgerEntryType.OPENING_PAYABLE;
            case "ADVANCE", "OPENING_ADVANCE" -> LedgerEntryType.OPENING_ADVANCE;
            default ->
                    throw new ValidationException(
                            ErrorCodes.VALIDATION_FAILED,
                            "Opening balance type must be OPENING_PAYABLE or OPENING_ADVANCE.");
        };
    }

    private static boolean matchesQuery(Supplier supplier, String needle) {
        return containsIgnoreCase(supplier.getName(), needle)
                || containsIgnoreCase(supplier.getBusinessName(), needle)
                || containsIgnoreCase(supplier.getContactName(), needle);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private static String formatDecimal(BigDecimal value) {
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

    public record PaymentInput(
            SupplierPaymentMethod method,
            BigDecimal amount,
            String reference,
            String note,
            UUID purchaseOrderId) {}

    public record AdjustmentInput(String direction, BigDecimal amount, String note) {}

    public record OpeningBalanceInput(String type, BigDecimal amount, String note) {}

    public record LedgerWriteOutcome(Map<String, Object> body, boolean created) {}
}
