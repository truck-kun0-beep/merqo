package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.LocationAssignmentRepository;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostEditPolicy;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.EffectiveCostResolver.CostSource;
import com.merqo.finance.domain.EffectiveCostResolver.EffectiveCost;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.persistence.CostEntryVersionEntity;
import com.merqo.finance.persistence.CostEntryVersionRepository;
import com.merqo.finance.persistence.CostScheduleVersionEntity;
import com.merqo.finance.persistence.CostScheduleVersionRepository;
import com.merqo.finance.service.CostSupport.CostSlotKey;
import com.merqo.finance.service.CostSupport.UserSummary;
import com.merqo.finance.service.CostSupport.WinnerMeta;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Service for monthly operating cost grid resolution, append-only entry/schedule writes, and
 * version history.
 */
@Service
public class CostService {

    private final CostCategoryRepository categoryRepository;
    private final CostEntryVersionRepository entryRepository;
    private final CostScheduleVersionRepository scheduleRepository;
    private final LocationRepository locationRepository;
    private final LocationAssignmentRepository assignmentRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;
    private final Clock clock;

    public CostService(
            CostCategoryRepository categoryRepository,
            CostEntryVersionRepository entryRepository,
            CostScheduleVersionRepository scheduleRepository,
            LocationRepository locationRepository,
            LocationAssignmentRepository assignmentRepository,
            AppUserRepository userRepository,
            AuditService auditService,
            Clock clock) {
        this.categoryRepository = categoryRepository;
        this.entryRepository = entryRepository;
        this.scheduleRepository = scheduleRepository;
        this.locationRepository = locationRepository;
        this.assignmentRepository = assignmentRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** One resolved cell in the monthly cost grid. */
    public record CostGridRowView(
            UUID locationId,
            String locationCode,
            String locationName,
            UUID categoryId,
            String categoryCode,
            String categoryLabel,
            CostKind kind,
            boolean employeePay,
            UUID employeeId,
            String employeeName,
            BigDecimal amount,
            CostSource source,
            boolean unconfirmed,
            BigDecimal scheduledAmount,
            BigDecimal entryAmount,
            String note,
            UUID lastSetBy,
            String lastSetByName,
            Instant lastSetAt,
            boolean editable) {}

    /** Employee option returned to owners for employee-pay lines. */
    public record CostEmployeeOptionView(
            UUID id,
            String username,
            String fullName,
            AccountType accountType,
            List<UUID> locationIds) {}

    /** Scope header returned in the cost grid. */
    public record CostLocationOptionView(UUID id, String code, String name, boolean central) {}

    /** Monthly cost grid response. */
    public record CostGridView(
            String month,
            BigDecimal totalEffective,
            BigDecimal totalConfirmed,
            int unconfirmedCount,
            List<CostLocationOptionView> scopes,
            List<CostGridRowView> rows,
            List<CostEmployeeOptionView> employees) {}

    /** Write result returned when saving a cost entry or schedule. */
    public record CostWriteResultView(
            String writeKind, String month, boolean unchanged, CostGridRowView row) {}

    /** Input to set a monthly cost entry. */
    public record SetEntryInput(
            UUID locationId,
            UUID categoryId,
            UUID employeeId,
            String month,
            BigDecimal amount,
            String note) {}

    /** Input to set a recurring monthly cost schedule. */
    public record SetScheduleInput(
            UUID locationId,
            UUID categoryId,
            UUID employeeId,
            String effectiveMonth,
            BigDecimal amount,
            String note) {}

    /** One historical entry or schedule change record. */
    public record CostHistoryItemView(
            UUID id,
            String writeKind,
            UUID locationId,
            String locationCode,
            String locationName,
            UUID categoryId,
            String categoryCode,
            String categoryLabel,
            UUID employeeId,
            String employeeName,
            String month,
            BigDecimal amount,
            BigDecimal previousAmount,
            String note,
            UUID who,
            String whoUsername,
            String whoName,
            Instant when,
            long seq) {}

    @Transactional(readOnly = true)
    public CostGridView getGrid(
            AccessContext context, String rawMonth, UUID requestedLocationId, boolean centralOnly) {
        CostMonth targetMonth =
                rawMonth == null || rawMonth.isBlank()
                        ? CostMonth.of(BusinessTime.today(clock))
                        : CostMonth.parse(rawMonth.trim());
        FinanceVisibility visibility = FinanceVisibility.of(context);

        List<Location> allActiveLocations = locationRepository.findByActiveTrueOrderByCodeAsc();
        Map<UUID, Location> locationById = new HashMap<>();
        for (Location loc : locationRepository.findAllByOrderByCodeAsc()) {
            locationById.put(loc.getId(), loc);
        }

        List<Location> targetLocations = new ArrayList<>();
        boolean includeCentral = false;

        if (centralOnly) {
            CostSupport.requireCompanyVisibility(visibility);
            includeCentral = true;
        } else if (requestedLocationId != null) {
            CostSupport.requireCostReadAtLocation(
                    context, visibility, locationRepository, requestedLocationId);
            targetLocations.add(locationById.get(requestedLocationId));
        } else {
            for (Location loc : allActiveLocations) {
                if (visibility.canSeeCosts(loc.getId())) {
                    targetLocations.add(loc);
                }
            }
            if (visibility.canSeeCompany()) {
                includeCentral = true;
            }
            if (targetLocations.isEmpty() && !includeCentral) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN, "You do not have permission to view costs.");
            }
        }

        List<CostCategory> visibleCategories =
                categoryRepository.findByIsActiveTrueOrderBySortOrderAscLabelAsc().stream()
                        .map(CostCategoryEntity::toDomain)
                        .filter(c -> visibility.canSeeEmployeePay() || !c.isEmployeePay())
                        .toList();

        List<CostEntryVersionEntity> monthEntries =
                entryRepository.findByMonthOrderBySeqAsc(targetMonth.firstDay());
        List<CostScheduleVersionEntity> schedulesUpToMonth =
                scheduleRepository.findByEffectiveMonthLessThanEqualOrderBySeqAsc(
                        targetMonth.firstDay());

        Map<CostSlotKey, List<CostEntryVersionEntity>> entriesBySlot = new HashMap<>();
        for (CostEntryVersionEntity e : monthEntries) {
            entriesBySlot
                    .computeIfAbsent(
                            new CostSlotKey(
                                    e.getLocationId(), e.getCategoryId(), e.getEmployeeId()),
                            k -> new ArrayList<>())
                    .add(e);
        }

        Map<CostSlotKey, List<CostScheduleVersionEntity>> schedulesBySlot = new HashMap<>();
        Map<CostSlotKey, Set<UUID>> employeesByScopeCategory = new HashMap<>();
        for (CostScheduleVersionEntity s : schedulesUpToMonth) {
            CostSlotKey key =
                    new CostSlotKey(s.getLocationId(), s.getCategoryId(), s.getEmployeeId());
            schedulesBySlot.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
            if (s.getEmployeeId() != null) {
                employeesByScopeCategory
                        .computeIfAbsent(
                                new CostSlotKey(s.getLocationId(), s.getCategoryId(), null),
                                k -> new LinkedHashSet<>())
                        .add(s.getEmployeeId());
            }
        }
        for (CostEntryVersionEntity e : monthEntries) {
            if (e.getEmployeeId() != null) {
                employeesByScopeCategory
                        .computeIfAbsent(
                                new CostSlotKey(e.getLocationId(), e.getCategoryId(), null),
                                k -> new LinkedHashSet<>())
                        .add(e.getEmployeeId());
            }
        }

        Set<UUID> userIdsToLoad = new HashSet<>();
        for (CostEntryVersionEntity e : monthEntries) {
            userIdsToLoad.add(e.getSetBy());
            if (e.getEmployeeId() != null) {
                userIdsToLoad.add(e.getEmployeeId());
            }
        }
        for (CostScheduleVersionEntity s : schedulesUpToMonth) {
            userIdsToLoad.add(s.getSetBy());
            if (s.getEmployeeId() != null) {
                userIdsToLoad.add(s.getEmployeeId());
            }
        }
        Map<UUID, UserSummary> users = CostSupport.loadUserSummaries(userRepository, userIdsToLoad);

        List<CostLocationOptionView> scopeOptions = new ArrayList<>();
        if (includeCentral) {
            scopeOptions.add(
                    new CostLocationOptionView(null, "CENTRAL", "Central / Company-wide", true));
        }
        for (Location loc : targetLocations) {
            scopeOptions.add(
                    new CostLocationOptionView(loc.getId(), loc.getCode(), loc.getName(), false));
        }

        List<CostGridRowView> rows = new ArrayList<>();
        for (CostLocationOptionView scope : scopeOptions) {
            for (CostCategory cat : visibleCategories) {
                if (cat.isEmployeePay()) {
                    Set<UUID> empIds =
                            employeesByScopeCategory.getOrDefault(
                                    new CostSlotKey(scope.id(), cat.id(), null), Set.of());
                    CostSlotKey baseKey = new CostSlotKey(scope.id(), cat.id(), null);
                    boolean hasBaseData =
                            entriesBySlot.containsKey(baseKey)
                                    || schedulesBySlot.containsKey(baseKey);
                    if (empIds.isEmpty() || hasBaseData) {
                        rows.add(
                                buildGridRow(
                                        context,
                                        visibility,
                                        targetMonth,
                                        scope,
                                        cat,
                                        null,
                                        entriesBySlot.get(baseKey),
                                        schedulesBySlot.get(baseKey),
                                        users));
                    }
                    List<UUID> sortedEmpIds =
                            empIds.stream()
                                    .sorted(
                                            Comparator.comparing(
                                                    id ->
                                                            users.containsKey(id)
                                                                    ? users.get(id).fullName()
                                                                    : id.toString()))
                                    .toList();
                    for (UUID empId : sortedEmpIds) {
                        CostSlotKey empKey = new CostSlotKey(scope.id(), cat.id(), empId);
                        rows.add(
                                buildGridRow(
                                        context,
                                        visibility,
                                        targetMonth,
                                        scope,
                                        cat,
                                        empId,
                                        entriesBySlot.get(empKey),
                                        schedulesBySlot.get(empKey),
                                        users));
                    }
                } else {
                    CostSlotKey key = new CostSlotKey(scope.id(), cat.id(), null);
                    rows.add(
                            buildGridRow(
                                    context,
                                    visibility,
                                    targetMonth,
                                    scope,
                                    cat,
                                    null,
                                    entriesBySlot.get(key),
                                    schedulesBySlot.get(key),
                                    users));
                }
            }
        }

        Money totalEffective = Money.ZERO;
        Money totalConfirmed = Money.ZERO;
        int unconfirmedCount = 0;
        for (CostGridRowView row : rows) {
            Money rowMoney = Money.of(row.amount());
            totalEffective = totalEffective.plus(rowMoney);
            if (row.unconfirmed()) {
                unconfirmedCount++;
            } else {
                totalConfirmed = totalConfirmed.plus(rowMoney);
            }
        }

        List<CostEmployeeOptionView> employees = List.of();
        if (visibility.canSeeEmployeePay()) {
            employees = loadEmployeeOptions();
        }

        return new CostGridView(
                targetMonth.toString(),
                totalEffective.amount(),
                totalConfirmed.amount(),
                unconfirmedCount,
                scopeOptions,
                rows,
                employees);
    }

    @Transactional
    public CostWriteResultView setEntry(AccessContext context, SetEntryInput input) {
        if (!context.isOwner()
                && !context.can(Permission.COST_EDIT_FIXED)
                && context.visibleLocationIds(Permission.COST_EDIT_VARIABLE).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to edit costs.");
        }
        if (input == null || input.categoryId() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN, "Cost category is required.");
        }
        CostMonth targetMonth = CostMonth.parse(input.month());
        CostCategoryEntity categoryEntity =
                categoryRepository
                        .findById(input.categoryId())
                        .orElseThrow(
                                () ->
                                        FinanceRuleException.validation(
                                                ErrorCodes.COST_CATEGORY_UNKNOWN,
                                                "Unknown cost category."));
        CostCategory category = categoryEntity.toDomain();
        Location location = resolveOptionalLocation(input.locationId());
        validateOptionalEmployee(input.employeeId());
        Money newAmount = CostSupport.parseMoney(input.amount(), "amount");
        String note = CostSupport.normalizeNote(input.note());

        List<CostEntryVersionEntity> slotEntries =
                CostSupport.filterEntriesSlot(
                        entryRepository.findByMonthOrderBySeqAsc(targetMonth.firstDay()),
                        input.locationId(),
                        category.id(),
                        input.employeeId());
        List<CostScheduleVersionEntity> slotSchedules =
                CostSupport.filterSchedulesSlot(
                        scheduleRepository.findByEffectiveMonthLessThanEqualOrderBySeqAsc(
                                targetMonth.firstDay()),
                        input.locationId(),
                        category.id(),
                        input.employeeId());

        EffectiveCost existingEffective =
                CostSupport.resolveSlot(targetMonth, slotEntries, slotSchedules);
        CostEditPolicy.validateCostWrite(
                context,
                category,
                input.locationId(),
                input.employeeId(),
                targetMonth,
                newAmount,
                existingEffective.amount(),
                note,
                clock);

        CostEntryVersionEntity latestEntry =
                CostSupport.latestEntryForMonth(slotEntries, targetMonth);
        if (latestEntry != null && Money.of(latestEntry.getAmount()).compareTo(newAmount) == 0) {
            CostGridRowView row =
                    buildSingleRowView(
                            context,
                            targetMonth,
                            location,
                            category,
                            input.employeeId(),
                            slotEntries,
                            slotSchedules);
            return new CostWriteResultView("ENTRY", targetMonth.toString(), true, row);
        }

        Instant now = BusinessTime.now(clock);
        CostEntryVersionEntity saved =
                entryRepository.save(
                        new CostEntryVersionEntity(
                                UUID.randomUUID(),
                                input.locationId(),
                                category.id(),
                                input.employeeId(),
                                targetMonth.firstDay(),
                                newAmount.amount(),
                                note,
                                context.getUserId(),
                                now));

        Map<String, Object> oldValues = new LinkedHashMap<>();
        if (existingEffective.source() != CostSource.NONE) {
            oldValues.put("amount", existingEffective.amount().amount());
            oldValues.put("source", existingEffective.source().name());
        }
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("categoryCode", category.code());
        newValues.put("month", targetMonth.toString());
        newValues.put("amount", newAmount.amount());
        if (note != null) {
            newValues.put("note", note);
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.COST_ENTRY_SET,
                        "COST_ENTRY",
                        saved.getId(),
                        input.locationId(),
                        context.getUserId(),
                        context.getUsername(),
                        oldValues,
                        newValues,
                        null,
                        null));

        List<CostEntryVersionEntity> updatedEntries = new ArrayList<>(slotEntries);
        updatedEntries.add(saved);
        CostGridRowView row =
                buildSingleRowView(
                        context,
                        targetMonth,
                        location,
                        category,
                        input.employeeId(),
                        updatedEntries,
                        slotSchedules);
        return new CostWriteResultView("ENTRY", targetMonth.toString(), false, row);
    }

    @Transactional
    public CostWriteResultView setSchedule(AccessContext context, SetScheduleInput input) {
        if (!context.isOwner()
                && !context.can(Permission.COST_EDIT_FIXED)
                && context.visibleLocationIds(Permission.COST_EDIT_VARIABLE).isEmpty()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to edit costs.");
        }
        if (input == null || input.categoryId() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN, "Cost category is required.");
        }
        CostMonth effectiveMonth = CostMonth.parse(input.effectiveMonth());
        CostCategoryEntity categoryEntity =
                categoryRepository
                        .findById(input.categoryId())
                        .orElseThrow(
                                () ->
                                        FinanceRuleException.validation(
                                                ErrorCodes.COST_CATEGORY_UNKNOWN,
                                                "Unknown cost category."));
        CostCategory category = categoryEntity.toDomain();
        Location location = resolveOptionalLocation(input.locationId());
        validateOptionalEmployee(input.employeeId());
        Money newAmount = CostSupport.parseMoney(input.amount(), "amount");
        String note = CostSupport.normalizeNote(input.note());

        List<CostEntryVersionEntity> slotEntries =
                CostSupport.filterEntriesSlot(
                        entryRepository.findByMonthOrderBySeqAsc(effectiveMonth.firstDay()),
                        input.locationId(),
                        category.id(),
                        input.employeeId());
        List<CostScheduleVersionEntity> slotSchedules =
                CostSupport.filterSchedulesSlot(
                        scheduleRepository.findByEffectiveMonthLessThanEqualOrderBySeqAsc(
                                effectiveMonth.firstDay()),
                        input.locationId(),
                        category.id(),
                        input.employeeId());

        EffectiveCost existingScheduleEffective =
                CostSupport.resolveScheduleOnly(effectiveMonth, slotSchedules);
        CostEditPolicy.validateCostWrite(
                context,
                category,
                input.locationId(),
                input.employeeId(),
                effectiveMonth,
                newAmount,
                existingScheduleEffective.amount(),
                note,
                clock);

        CostScheduleVersionEntity latestSchedule =
                CostSupport.latestScheduleUpToMonth(slotSchedules, effectiveMonth);
        if (latestSchedule != null
                && Money.of(latestSchedule.getAmount()).compareTo(newAmount) == 0) {
            CostGridRowView row =
                    buildSingleRowView(
                            context,
                            effectiveMonth,
                            location,
                            category,
                            input.employeeId(),
                            slotEntries,
                            slotSchedules);
            return new CostWriteResultView("SCHEDULE", effectiveMonth.toString(), true, row);
        }

        Instant now = BusinessTime.now(clock);
        CostScheduleVersionEntity saved =
                scheduleRepository.save(
                        new CostScheduleVersionEntity(
                                UUID.randomUUID(),
                                input.locationId(),
                                category.id(),
                                input.employeeId(),
                                effectiveMonth.firstDay(),
                                newAmount.amount(),
                                note,
                                context.getUserId(),
                                now));

        Map<String, Object> oldValues = new LinkedHashMap<>();
        if (latestSchedule != null) {
            oldValues.put("amount", Money.of(latestSchedule.getAmount()).amount());
            oldValues.put(
                    "effectiveMonth", CostMonth.of(latestSchedule.getEffectiveMonth()).toString());
        }
        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("categoryCode", category.code());
        newValues.put("effectiveMonth", effectiveMonth.toString());
        newValues.put("amount", newAmount.amount());
        if (note != null) {
            newValues.put("note", note);
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.COST_SCHEDULE_SET,
                        "COST_SCHEDULE",
                        saved.getId(),
                        input.locationId(),
                        context.getUserId(),
                        context.getUsername(),
                        oldValues,
                        newValues,
                        null,
                        null));

        List<CostScheduleVersionEntity> updatedSchedules = new ArrayList<>(slotSchedules);
        updatedSchedules.add(saved);
        CostGridRowView row =
                buildSingleRowView(
                        context,
                        effectiveMonth,
                        location,
                        category,
                        input.employeeId(),
                        slotEntries,
                        updatedSchedules);
        return new CostWriteResultView("SCHEDULE", effectiveMonth.toString(), false, row);
    }

    @Transactional(readOnly = true)
    public List<CostHistoryItemView> getHistory(
            AccessContext context, UUID locationId, boolean centralOnly, UUID categoryId) {
        FinanceVisibility visibility = FinanceVisibility.of(context);
        Set<UUID> visibleLocations;
        boolean includeCentral = false;

        if (centralOnly) {
            CostSupport.requireCompanyVisibility(visibility);
            visibleLocations = Set.of();
            includeCentral = true;
        } else if (locationId != null) {
            CostSupport.requireCostReadAtLocation(
                    context, visibility, locationRepository, locationId);
            visibleLocations = Set.of(locationId);
        } else {
            Set<UUID> allIds = Set.copyOf(locationRepository.findAllIds());
            visibleLocations = visibility.costLocations(allIds);
            includeCentral = visibility.canSeeCompany();
            if (visibleLocations.isEmpty() && !includeCentral) {
                throw new ForbiddenException(
                        ErrorCodes.FORBIDDEN, "You do not have permission to view cost history.");
            }
        }

        Map<UUID, CostCategory> categoriesById = new HashMap<>();
        for (CostCategoryEntity c : categoryRepository.findAll()) {
            categoriesById.put(c.getId(), c.toDomain());
        }

        if (categoryId != null && !categoriesById.containsKey(categoryId)) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN, "Unknown cost category.");
        }

        Map<UUID, Location> locationsById = new HashMap<>();
        for (Location loc : locationRepository.findAll()) {
            locationsById.put(loc.getId(), loc);
        }

        List<CostEntryVersionEntity> rawEntries = entryRepository.findAllByOrderBySeqDesc();
        List<CostScheduleVersionEntity> rawSchedules = scheduleRepository.findAllByOrderBySeqDesc();

        // Compute previousAmount per slot chronologically (ascending seq)
        Map<EntryHistoryKey, BigDecimal> prevEntryById = computePreviousEntryAmounts(rawEntries);
        Map<ScheduleHistoryKey, BigDecimal> prevScheduleById =
                computePreviousScheduleAmounts(rawSchedules);

        Set<UUID> userIds = new HashSet<>();
        for (CostEntryVersionEntity e : rawEntries) {
            userIds.add(e.getSetBy());
            if (e.getEmployeeId() != null) {
                userIds.add(e.getEmployeeId());
            }
        }
        for (CostScheduleVersionEntity s : rawSchedules) {
            userIds.add(s.getSetBy());
            if (s.getEmployeeId() != null) {
                userIds.add(s.getEmployeeId());
            }
        }
        Map<UUID, UserSummary> users = CostSupport.loadUserSummaries(userRepository, userIds);

        List<CostHistoryItemView> items = new ArrayList<>();
        for (CostEntryVersionEntity e : rawEntries) {
            CostCategory cat = categoriesById.get(e.getCategoryId());
            if (cat == null) {
                continue;
            }
            if (!isHistoryRowVisible(
                    e.getLocationId(),
                    cat,
                    categoryId,
                    visibleLocations,
                    includeCentral,
                    visibility)) {
                continue;
            }
            items.add(
                    toHistoryItem(
                            "ENTRY",
                            e.getId(),
                            e.getLocationId(),
                            locationsById.get(e.getLocationId()),
                            cat,
                            e.getEmployeeId(),
                            CostMonth.of(e.getMonth()).toString(),
                            e.getAmount(),
                            prevEntryById.get(new EntryHistoryKey(e.getId())),
                            e.getNote(),
                            e.getSetBy(),
                            e.getSetAt(),
                            e.getSeq(),
                            visibility,
                            users));
        }

        for (CostScheduleVersionEntity s : rawSchedules) {
            CostCategory cat = categoriesById.get(s.getCategoryId());
            if (cat == null) {
                continue;
            }
            if (!isHistoryRowVisible(
                    s.getLocationId(),
                    cat,
                    categoryId,
                    visibleLocations,
                    includeCentral,
                    visibility)) {
                continue;
            }
            items.add(
                    toHistoryItem(
                            "SCHEDULE",
                            s.getId(),
                            s.getLocationId(),
                            locationsById.get(s.getLocationId()),
                            cat,
                            s.getEmployeeId(),
                            CostMonth.of(s.getEffectiveMonth()).toString(),
                            s.getAmount(),
                            prevScheduleById.get(new ScheduleHistoryKey(s.getId())),
                            s.getNote(),
                            s.getSetBy(),
                            s.getSetAt(),
                            s.getSeq(),
                            visibility,
                            users));
        }

        items.sort(
                Comparator.comparing(CostHistoryItemView::when)
                        .reversed()
                        .thenComparing(
                                Comparator.comparingLong(CostHistoryItemView::seq).reversed()));
        return items;
    }

    /** Resolves total monthly central (company-wide, locationId = null) cost for a month. */
    @Transactional(readOnly = true)
    public Money resolveCentralTotalForMonth(CostMonth month) {
        List<CostCategory> categories =
                categoryRepository.findAll().stream().map(CostCategoryEntity::toDomain).toList();
        List<CostEntryVersionEntity> monthEntries =
                entryRepository.findByMonthOrderBySeqAsc(month.firstDay());
        List<CostScheduleVersionEntity> schedules =
                scheduleRepository.findByEffectiveMonthLessThanEqualOrderBySeqAsc(month.firstDay());

        Map<CostSlotKey, List<CostEntryVersionEntity>> centralEntries = new HashMap<>();
        for (CostEntryVersionEntity e : monthEntries) {
            if (e.getLocationId() == null) {
                centralEntries
                        .computeIfAbsent(
                                new CostSlotKey(null, e.getCategoryId(), e.getEmployeeId()),
                                k -> new ArrayList<>())
                        .add(e);
            }
        }
        Map<CostSlotKey, List<CostScheduleVersionEntity>> centralSchedules = new HashMap<>();
        for (CostScheduleVersionEntity s : schedules) {
            if (s.getLocationId() == null) {
                centralSchedules
                        .computeIfAbsent(
                                new CostSlotKey(null, s.getCategoryId(), s.getEmployeeId()),
                                k -> new ArrayList<>())
                        .add(s);
            }
        }

        Set<CostSlotKey> allSlots = new LinkedHashSet<>();
        allSlots.addAll(centralEntries.keySet());
        allSlots.addAll(centralSchedules.keySet());

        Map<UUID, CostCategory> categoryMap = new HashMap<>();
        for (CostCategory cat : categories) {
            categoryMap.put(cat.id(), cat);
        }

        Money total = Money.ZERO;
        for (CostSlotKey slot : allSlots) {
            if (!categoryMap.containsKey(slot.categoryId())) {
                continue;
            }
            EffectiveCost resolved =
                    CostSupport.resolveSlot(
                            month, centralEntries.get(slot), centralSchedules.get(slot));
            total = total.plus(resolved.amount());
        }
        return total;
    }

    private CostGridRowView buildSingleRowView(
            AccessContext context,
            CostMonth targetMonth,
            Location location,
            CostCategory category,
            UUID employeeId,
            List<CostEntryVersionEntity> slotEntries,
            List<CostScheduleVersionEntity> slotSchedules) {
        FinanceVisibility visibility = FinanceVisibility.of(context);
        Set<UUID> userIds = new HashSet<>();
        for (CostEntryVersionEntity e : slotEntries) {
            userIds.add(e.getSetBy());
        }
        for (CostScheduleVersionEntity s : slotSchedules) {
            userIds.add(s.getSetBy());
        }
        if (employeeId != null) {
            userIds.add(employeeId);
        }
        Map<UUID, UserSummary> users = CostSupport.loadUserSummaries(userRepository, userIds);
        CostLocationOptionView scope =
                location == null
                        ? new CostLocationOptionView(
                                null, "CENTRAL", "Central / Company-wide", true)
                        : new CostLocationOptionView(
                                location.getId(), location.getCode(), location.getName(), false);
        return buildGridRow(
                context,
                visibility,
                targetMonth,
                scope,
                category,
                employeeId,
                slotEntries,
                slotSchedules,
                users);
    }

    private CostGridRowView buildGridRow(
            AccessContext context,
            FinanceVisibility visibility,
            CostMonth targetMonth,
            CostLocationOptionView scope,
            CostCategory category,
            UUID employeeId,
            List<CostEntryVersionEntity> slotEntries,
            List<CostScheduleVersionEntity> slotSchedules,
            Map<UUID, UserSummary> users) {
        EffectiveCost resolved = CostSupport.resolveSlot(targetMonth, slotEntries, slotSchedules);
        CostScheduleVersionEntity latestSched =
                CostSupport.latestScheduleUpToMonth(slotSchedules, targetMonth);
        CostEntryVersionEntity latestEntry =
                CostSupport.latestEntryForMonth(slotEntries, targetMonth);
        WinnerMeta meta = CostSupport.winnerMeta(targetMonth, resolved, slotEntries, slotSchedules);
        UserSummary setByUser = meta.setBy() != null ? users.get(meta.setBy()) : null;
        UserSummary employee =
                (employeeId != null && visibility.canSeeEmployeePay())
                        ? users.get(employeeId)
                        : null;

        boolean editable = CostSupport.canEditSlot(context, category, scope.id(), employeeId);

        return new CostGridRowView(
                scope.id(),
                scope.code(),
                scope.name(),
                category.id(),
                category.code(),
                category.label(),
                category.kind(),
                category.isEmployeePay(),
                visibility.canSeeEmployeePay() ? employeeId : null,
                employee != null ? employee.fullName() : null,
                resolved.amount().amount(),
                resolved.source(),
                resolved.unconfirmed(),
                latestSched != null ? Money.of(latestSched.getAmount()).amount() : null,
                latestEntry != null ? Money.of(latestEntry.getAmount()).amount() : null,
                meta.note(),
                meta.setBy(),
                setByUser != null ? setByUser.fullName() : null,
                meta.setAt(),
                editable);
    }

    private Location resolveOptionalLocation(UUID locationId) {
        if (locationId == null) {
            return null;
        }
        return locationRepository
                .findById(locationId)
                .orElseThrow(
                        () -> new NotFoundException(ErrorCodes.NOT_FOUND, "Location not found."));
    }

    private void validateOptionalEmployee(UUID employeeId) {
        if (employeeId == null) {
            return;
        }
        if (!userRepository.existsById(employeeId)) {
            throw new NotFoundException(ErrorCodes.NOT_FOUND, "Employee not found.");
        }
    }

    private List<CostEmployeeOptionView> loadEmployeeOptions() {
        List<AppUser> users =
                userRepository.findAll().stream()
                        .filter(AppUser::isActive)
                        .filter(u -> u.getAccountType() != AccountType.OWNER)
                        .sorted(Comparator.comparing(AppUser::getFullName))
                        .toList();
        List<CostEmployeeOptionView> result = new ArrayList<>();
        for (AppUser u : users) {
            List<UUID> locs =
                    assignmentRepository.findByUserIdAndEndedAtIsNull(u.getId()).stream()
                            .map(LocationAssignment::getLocationId)
                            .toList();
            result.add(
                    new CostEmployeeOptionView(
                            u.getId(), u.getUsername(), u.getFullName(), u.getAccountType(), locs));
        }
        return result;
    }

    private static boolean isHistoryRowVisible(
            UUID rowLocationId,
            CostCategory category,
            UUID filterCategoryId,
            Set<UUID> visibleLocations,
            boolean includeCentral,
            FinanceVisibility visibility) {
        if (!visibility.canSeeEmployeePay() && category.isEmployeePay()) {
            return false;
        }
        if (filterCategoryId != null && !Objects.equals(filterCategoryId, category.id())) {
            return false;
        }
        if (rowLocationId == null) {
            return includeCentral;
        }
        return visibleLocations.contains(rowLocationId);
    }

    private static CostHistoryItemView toHistoryItem(
            String writeKind,
            UUID id,
            UUID locationId,
            Location location,
            CostCategory category,
            UUID employeeId,
            String month,
            BigDecimal amount,
            BigDecimal previousAmount,
            String note,
            UUID setBy,
            Instant setAt,
            long seq,
            FinanceVisibility visibility,
            Map<UUID, UserSummary> users) {
        UserSummary actor = users.get(setBy);
        UserSummary employee =
                (employeeId != null && visibility.canSeeEmployeePay())
                        ? users.get(employeeId)
                        : null;
        return new CostHistoryItemView(
                id,
                writeKind,
                locationId,
                locationId == null
                        ? "CENTRAL"
                        : (location != null ? location.getCode() : "UNKNOWN"),
                locationId == null
                        ? "Central / Company-wide"
                        : (location != null ? location.getName() : "Unknown location"),
                category.id(),
                category.code(),
                category.label(),
                visibility.canSeeEmployeePay() ? employeeId : null,
                employee != null ? employee.fullName() : null,
                month,
                Money.of(amount).amount(),
                previousAmount != null ? Money.of(previousAmount).amount() : null,
                note,
                setBy,
                actor != null ? actor.username() : null,
                actor != null ? actor.fullName() : null,
                setAt,
                seq);
    }

    private record EntryHistoryKey(UUID id) {}

    private record ScheduleHistoryKey(UUID id) {}

    private record EntryMonthSlot(
            UUID locationId, UUID categoryId, UUID employeeId, CostMonth month) {}

    private static Map<EntryHistoryKey, BigDecimal> computePreviousEntryAmounts(
            List<CostEntryVersionEntity> rawDesc) {
        List<CostEntryVersionEntity> asc =
                rawDesc.stream()
                        .sorted(Comparator.comparingLong(CostEntryVersionEntity::getSeq))
                        .toList();
        Map<EntryMonthSlot, BigDecimal> latestBySlot = new HashMap<>();
        Map<EntryHistoryKey, BigDecimal> result = new HashMap<>();
        for (CostEntryVersionEntity e : asc) {
            EntryMonthSlot slot =
                    new EntryMonthSlot(
                            e.getLocationId(),
                            e.getCategoryId(),
                            e.getEmployeeId(),
                            CostMonth.of(e.getMonth()));
            BigDecimal prev = latestBySlot.get(slot);
            if (prev != null) {
                result.put(new EntryHistoryKey(e.getId()), prev);
            }
            latestBySlot.put(slot, e.getAmount());
        }
        return result;
    }

    private static Map<ScheduleHistoryKey, BigDecimal> computePreviousScheduleAmounts(
            List<CostScheduleVersionEntity> rawDesc) {
        List<CostScheduleVersionEntity> asc =
                rawDesc.stream()
                        .sorted(Comparator.comparingLong(CostScheduleVersionEntity::getSeq))
                        .toList();
        Map<EntryMonthSlot, BigDecimal> latestBySlot = new HashMap<>();
        Map<ScheduleHistoryKey, BigDecimal> result = new HashMap<>();
        for (CostScheduleVersionEntity s : asc) {
            EntryMonthSlot slot =
                    new EntryMonthSlot(
                            s.getLocationId(),
                            s.getCategoryId(),
                            s.getEmployeeId(),
                            CostMonth.of(s.getEffectiveMonth()));
            BigDecimal prev = latestBySlot.get(slot);
            if (prev != null) {
                result.put(new ScheduleHistoryKey(s.getId()), prev);
            }
            latestBySlot.put(slot, s.getAmount());
        }
        return result;
    }
}
