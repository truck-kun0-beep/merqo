package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.LocationType;
import com.merqo.common.money.Money;
import com.merqo.finance.domain.AllocationMethod;
import com.merqo.finance.domain.CostAllocator;
import com.merqo.finance.domain.CostAllocator.AllocationTarget;
import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.CostProrator;
import com.merqo.finance.domain.EffectiveCostResolver.CostSource;
import com.merqo.finance.domain.EffectiveCostResolver.EffectiveCost;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.PeriodRange.MonthOverlap;
import com.merqo.finance.domain.ProfitFacts.CostLine;
import com.merqo.finance.persistence.AllocationRuleShareEntity;
import com.merqo.finance.persistence.AllocationRuleShareRepository;
import com.merqo.finance.persistence.AllocationRuleVersionEntity;
import com.merqo.finance.persistence.AllocationRuleVersionRepository;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.persistence.CostEntryVersionEntity;
import com.merqo.finance.persistence.CostEntryVersionRepository;
import com.merqo.finance.persistence.CostScheduleVersionEntity;
import com.merqo.finance.persistence.CostScheduleVersionRepository;
import com.merqo.finance.service.CostSupport.CostSlotKey;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;

/**
 * Resolves and prorates operating costs and central overhead allocations for any period in constant
 * batched database queries.
 */
@Service
public class FinanceCostCalculatorService {

    private static final UUID ALLOCATED_CENTRAL_CATEGORY_ID =
            UUID.fromString("00000000-0000-4000-8000-00000000c057");

    private final CostCategoryRepository categoryRepository;
    private final CostEntryVersionRepository entryRepository;
    private final CostScheduleVersionRepository scheduleRepository;
    private final AllocationRuleVersionRepository allocationRuleRepository;
    private final AllocationRuleShareRepository allocationShareRepository;
    private final LocationRepository locationRepository;
    private final FinanceFactRepository factRepository;

    public FinanceCostCalculatorService(
            CostCategoryRepository categoryRepository,
            CostEntryVersionRepository entryRepository,
            CostScheduleVersionRepository scheduleRepository,
            AllocationRuleVersionRepository allocationRuleRepository,
            AllocationRuleShareRepository allocationShareRepository,
            LocationRepository locationRepository,
            FinanceFactRepository factRepository) {
        this.categoryRepository = categoryRepository;
        this.entryRepository = entryRepository;
        this.scheduleRepository = scheduleRepository;
        this.allocationRuleRepository = allocationRuleRepository;
        this.allocationShareRepository = allocationShareRepository;
        this.locationRepository = locationRepository;
        this.factRepository = factRepository;
    }

    /** Resolved direct + allocated costs for a single location over a period. */
    public record LocationCostBreakdown(
            UUID locationId,
            List<CostLine> costLines,
            boolean unconfirmedCostsPresent,
            Money directTotal,
            Money allocatedCentralTotal) {}

    /** Loaded snapshot of cost definitions, versions, and rules across overlapped months. */
    public static final class CostSnapshot {
        private final Map<UUID, CostCategory> categoriesById;
        private final List<CostCategory> orderedCategories;
        private final List<Location> allocationTargets;
        private final Map<LocalDate, Map<CostSlotKey, List<CostEntryVersionEntity>>>
                entriesByMonthAndSlot;
        private final Map<CostSlotKey, List<CostScheduleVersionEntity>> schedulesBySlot;
        private final Set<CostSlotKey> allSlots;
        private final List<AllocationRuleVersionEntity> rulesDesc;
        private final Map<UUID, List<AllocationRuleShareEntity>> sharesByRuleId;

        CostSnapshot(
                Map<UUID, CostCategory> categoriesById,
                List<CostCategory> orderedCategories,
                List<Location> allocationTargets,
                Map<LocalDate, Map<CostSlotKey, List<CostEntryVersionEntity>>>
                        entriesByMonthAndSlot,
                Map<CostSlotKey, List<CostScheduleVersionEntity>> schedulesBySlot,
                Set<CostSlotKey> allSlots,
                List<AllocationRuleVersionEntity> rulesDesc,
                Map<UUID, List<AllocationRuleShareEntity>> sharesByRuleId) {
            this.categoriesById = categoriesById;
            this.orderedCategories = orderedCategories;
            this.allocationTargets = allocationTargets;
            this.entriesByMonthAndSlot = entriesByMonthAndSlot;
            this.schedulesBySlot = schedulesBySlot;
            this.allSlots = allSlots;
            this.rulesDesc = rulesDesc;
            this.sharesByRuleId = sharesByRuleId;
        }
    }

    /** Loads all cost data needed for one or more date ranges in O(1) queries. */
    @Transactional(readOnly = true)
    public CostSnapshot loadSnapshot(LocalDate maxDate) {
        List<CostCategoryEntity> catEntities =
                categoryRepository.findAllByOrderBySortOrderAscLabelAsc();
        Map<UUID, CostCategory> categoriesById = new HashMap<>();
        List<CostCategory> orderedCategories = new ArrayList<>();
        for (CostCategoryEntity c : catEntities) {
            CostCategory d = c.toDomain();
            categoriesById.put(d.id(), d);
            orderedCategories.add(d);
        }

        List<Location> allocationTargets =
                locationRepository.findByActiveTrueOrderByCodeAsc().stream()
                        .filter(
                                loc ->
                                        loc.getLocationType() == LocationType.BRANCH
                                                || loc.isOnlineFulfillment())
                        .toList();

        LocalDate maxMonthFirstDay = CostMonth.of(maxDate).firstDay();
        List<CostEntryVersionEntity> allEntries = entryRepository.findAllByOrderBySeqDesc();
        List<CostScheduleVersionEntity> allSchedules =
                scheduleRepository.findByEffectiveMonthLessThanEqualOrderBySeqAsc(maxMonthFirstDay);

        Map<LocalDate, Map<CostSlotKey, List<CostEntryVersionEntity>>> entriesByMonth =
                new HashMap<>();
        Set<CostSlotKey> allSlots = new LinkedHashSet<>();
        for (CostEntryVersionEntity e : allEntries) {
            CostSlotKey key =
                    new CostSlotKey(e.getLocationId(), e.getCategoryId(), e.getEmployeeId());
            allSlots.add(key);
            entriesByMonth
                    .computeIfAbsent(e.getMonth(), m -> new HashMap<>())
                    .computeIfAbsent(key, k -> new ArrayList<>())
                    .add(e);
        }

        Map<CostSlotKey, List<CostScheduleVersionEntity>> schedulesBySlot = new HashMap<>();
        for (CostScheduleVersionEntity s : allSchedules) {
            CostSlotKey key =
                    new CostSlotKey(s.getLocationId(), s.getCategoryId(), s.getEmployeeId());
            allSlots.add(key);
            schedulesBySlot.computeIfAbsent(key, k -> new ArrayList<>()).add(s);
        }

        List<AllocationRuleVersionEntity> rulesDesc =
                allocationRuleRepository.findAllByOrderByEffectiveMonthDescSeqDesc();
        Map<UUID, List<AllocationRuleShareEntity>> sharesByRule = new HashMap<>();
        if (!rulesDesc.isEmpty()) {
            List<UUID> ruleIds =
                    rulesDesc.stream().map(AllocationRuleVersionEntity::getId).toList();
            for (AllocationRuleShareEntity s : allocationShareRepository.findByRuleIdIn(ruleIds)) {
                sharesByRule.computeIfAbsent(s.getRuleId(), k -> new ArrayList<>()).add(s);
            }
        }

        return new CostSnapshot(
                categoriesById,
                orderedCategories,
                allocationTargets,
                entriesByMonth,
                schedulesBySlot,
                allSlots,
                rulesDesc,
                sharesByRule);
    }

    /**
     * Computes prorated direct and allocated central cost lines per requested location over {@code
     * range}. Supports what-if hypothetical overrides (used by {@code POST /costs/preview} in Slice
     * D).
     */
    public Map<UUID, LocationCostBreakdown> computeCosts(
            CostSnapshot snapshot,
            PeriodRange range,
            Collection<UUID> requestedLocationIds,
            boolean includeEmployeePay,
            Map<CostSlotKey, BigDecimal> hypotheticalMonthOverrides,
            CostMonth hypotheticalMonth) {
        Map<UUID, Map<UUID, Money>> directByLocCategory = new LinkedHashMap<>();
        Map<UUID, Money> allocatedByLocation = new LinkedHashMap<>();
        Map<UUID, Boolean> unconfirmedByLocation = new LinkedHashMap<>();
        for (UUID locId : requestedLocationIds) {
            directByLocCategory.put(locId, new LinkedHashMap<>());
            allocatedByLocation.put(locId, Money.ZERO);
            unconfirmedByLocation.put(locId, false);
        }

        List<UUID> allTargetIds = snapshot.allocationTargets.stream().map(Location::getId).toList();
        boolean anyUnconfirmedCentral = false;

        for (MonthOverlap overlap : range.monthOverlaps()) {
            CostMonth month = overlap.month();
            Map<CostSlotKey, List<CostEntryVersionEntity>> monthEntries =
                    snapshot.entriesByMonthAndSlot.getOrDefault(month.firstDay(), Map.of());

            Money monthCentralTotal = Money.ZERO;
            boolean monthHasUnconfirmedCentral = false;

            // Collect slots relevant for this month (either persisted or overridden in preview)
            Set<CostSlotKey> slotsForMonth = new LinkedHashSet<>(snapshot.allSlots);
            if (hypotheticalMonthOverrides != null && month.equals(hypotheticalMonth)) {
                slotsForMonth.addAll(hypotheticalMonthOverrides.keySet());
            }

            for (CostSlotKey slot : slotsForMonth) {
                CostCategory category = snapshot.categoriesById.get(slot.categoryId());
                if (category == null) {
                    continue;
                }
                if (!includeEmployeePay && category.isEmployeePay()) {
                    continue;
                }

                EffectiveCost resolved;
                if (hypotheticalMonthOverrides != null
                        && month.equals(hypotheticalMonth)
                        && hypotheticalMonthOverrides.containsKey(slot)) {
                    resolved =
                            new EffectiveCost(
                                    Money.of(hypotheticalMonthOverrides.get(slot)),
                                    CostSource.ENTRY,
                                    false);
                } else {
                    resolved =
                            CostSupport.resolveSlot(
                                    month,
                                    monthEntries.get(slot),
                                    snapshot.schedulesBySlot.get(slot));
                }

                if (resolved.amount().isZero()) {
                    continue;
                }
                Money prorated =
                        CostProrator.prorateMonth(
                                resolved.amount(), overlap.daysInRange(), overlap.daysInMonth());

                if (slot.locationId() == null) {
                    monthCentralTotal = monthCentralTotal.plus(prorated);
                    if (resolved.unconfirmed()) {
                        monthHasUnconfirmedCentral = true;
                    }
                } else if (directByLocCategory.containsKey(slot.locationId())) {
                    directByLocCategory
                            .get(slot.locationId())
                            .merge(category.id(), prorated, Money::plus);
                    if (resolved.unconfirmed()) {
                        unconfirmedByLocation.put(slot.locationId(), true);
                    }
                }
            }

            if (!monthCentralTotal.isZero() && !allTargetIds.isEmpty()) {
                if (monthHasUnconfirmedCentral) {
                    anyUnconfirmedCentral = true;
                }
                Map<UUID, Money> monthAlloc =
                        allocateCentralForMonth(snapshot, month, monthCentralTotal, allTargetIds);
                for (UUID locId : requestedLocationIds) {
                    Money share = monthAlloc.getOrDefault(locId, Money.ZERO);
                    if (!share.isZero()) {
                        allocatedByLocation.merge(locId, share, Money::plus);
                    }
                }
            }
        }

        Map<UUID, LocationCostBreakdown> result = new LinkedHashMap<>();
        for (UUID locId : requestedLocationIds) {
            Map<UUID, Money> catTotals = directByLocCategory.get(locId);
            List<CostLine> lines = new ArrayList<>();
            Money directTotal = Money.ZERO;
            for (CostCategory cat : snapshot.orderedCategories) {
                Money amt = catTotals.get(cat.id());
                if (amt != null && !amt.isZero()) {
                    lines.add(
                            new CostLine(
                                    cat.id(), cat.code(), cat.label(), cat.kind(), amt, false));
                    directTotal = directTotal.plus(amt);
                }
            }
            Money allocTotal = allocatedByLocation.getOrDefault(locId, Money.ZERO);
            if (!allocTotal.isZero()) {
                lines.add(
                        new CostLine(
                                ALLOCATED_CENTRAL_CATEGORY_ID,
                                "ALLOCATED_CENTRAL",
                                "Allocated central overhead",
                                CostKind.FIXED,
                                allocTotal,
                                true));
            }
            boolean unconfirmed =
                    unconfirmedByLocation.getOrDefault(locId, false)
                            || (anyUnconfirmedCentral && !allocTotal.isZero());
            result.put(
                    locId,
                    new LocationCostBreakdown(locId, lines, unconfirmed, directTotal, allocTotal));
        }
        return result;
    }

    /** Combines per-location breakdowns cleanly into an aggregated multi-location list of lines. */
    public static List<CostLine> combineCostLines(Collection<LocationCostBreakdown> breakdowns) {
        Map<UUID, CostLine> merged = new LinkedHashMap<>();
        Money allocatedTotal = Money.ZERO;
        for (LocationCostBreakdown b : breakdowns) {
            for (CostLine line : b.costLines()) {
                if (line.allocatedCentral()) {
                    allocatedTotal = allocatedTotal.plus(line.amount());
                } else {
                    merged.merge(
                            line.categoryId(),
                            line,
                            (a, c) ->
                                    new CostLine(
                                            a.categoryId(),
                                            a.code(),
                                            a.label(),
                                            a.kind(),
                                            a.amount().plus(c.amount()),
                                            false));
                }
            }
        }
        List<CostLine> result = new ArrayList<>(merged.values());
        if (!allocatedTotal.isZero()) {
            result.add(
                    new CostLine(
                            ALLOCATED_CENTRAL_CATEGORY_ID,
                            "ALLOCATED_CENTRAL",
                            "Allocated central overhead",
                            CostKind.FIXED,
                            allocatedTotal,
                            true));
        }
        return result;
    }

    /** Aggregates per-month net central costs over a range, prorated, without allocating. */
    public Money proratedCentralTotalForRange(
            CostSnapshot snapshot, PeriodRange range, boolean includeEmployeePay) {
        Money total = Money.ZERO;
        for (MonthOverlap overlap : range.monthOverlaps()) {
            CostMonth month = overlap.month();
            Map<CostSlotKey, List<CostEntryVersionEntity>> monthEntries =
                    snapshot.entriesByMonthAndSlot.getOrDefault(month.firstDay(), Map.of());
            for (CostSlotKey slot : snapshot.allSlots) {
                if (slot.locationId() != null) {
                    continue;
                }
                CostCategory category = snapshot.categoriesById.get(slot.categoryId());
                if (category == null || (!includeEmployeePay && category.isEmployeePay())) {
                    continue;
                }
                EffectiveCost resolved =
                        CostSupport.resolveSlot(
                                month, monthEntries.get(slot), snapshot.schedulesBySlot.get(slot));
                if (!resolved.amount().isZero()) {
                    total =
                            total.plus(
                                    CostProrator.prorateMonth(
                                            resolved.amount(),
                                            overlap.daysInRange(),
                                            overlap.daysInMonth()));
                }
            }
        }
        return total;
    }

    private Map<UUID, Money> allocateCentralForMonth(
            CostSnapshot snapshot, CostMonth month, Money centralAmount, List<UUID> allTargetIds) {
        AllocationRuleVersionEntity activeRule = null;
        for (AllocationRuleVersionEntity rule : snapshot.rulesDesc) {
            if (!CostMonth.of(rule.getEffectiveMonth()).isAfter(month)) {
                activeRule = rule;
                break;
            }
        }
        AllocationMethod method =
                activeRule != null ? activeRule.getMethod() : AllocationMethod.EQUAL;

        Map<UUID, BigDecimal> customPercents = Map.of();
        if (activeRule != null && method == AllocationMethod.CUSTOM_PERCENT) {
            customPercents = new HashMap<>();
            for (AllocationRuleShareEntity s :
                    snapshot.sharesByRuleId.getOrDefault(activeRule.getId(), List.of())) {
                customPercents.put(s.getLocationId(), s.getPercent());
            }
        }

        Map<UUID, Money> monthSalesByLocation = Map.of();
        if (method == AllocationMethod.BY_SALES) {
            monthSalesByLocation =
                    factRepository.fetchMonthlyNetSalesForAllLocations(
                            month.firstDay(), month.lastDay(), allTargetIds);
        }

        Map<UUID, Money> salesForTargets = monthSalesByLocation;
        List<AllocationTarget> targets =
                allTargetIds.stream()
                        .map(
                                id ->
                                        new AllocationTarget(
                                                id, salesForTargets.getOrDefault(id, Money.ZERO)))
                        .toList();

        return CostAllocator.allocate(centralAmount, method, targets, customPercents);
    }
}
