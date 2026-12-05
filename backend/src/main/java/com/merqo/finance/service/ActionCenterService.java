package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.domain.policy.Insight;
import com.merqo.finance.domain.policy.InsightContext;
import com.merqo.finance.domain.policy.InsightContext.InsightSettings;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightTarget;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/**
 * Evaluates all 15 Action Center {@link InsightRule} beans in parallel-safe Java, enforcing
 * per-user permission & location scope, per-type cap of 20 items, and severity ordering.
 */
@Service
public class ActionCenterService {

    public static final int MAX_ITEMS_PER_TYPE = 20;

    private final List<InsightRule> rules;
    private final ActionCenterReadPort readPort;
    private final LocationRepository locationRepository;
    private final SettingService settingService;
    private final Clock clock;

    public ActionCenterService(
            List<InsightRule> rules,
            ActionCenterReadPort readPort,
            LocationRepository locationRepository,
            SettingService settingService,
            Clock clock) {
        this.rules = rules;
        this.readPort = readPort;
        this.locationRepository = locationRepository;
        this.settingService = settingService;
        this.clock = clock;
    }

    /** Serializable Action Center alert item. */
    public record ActionCenterItemView(
            InsightType type,
            Severity severity,
            UUID locationId,
            String locationCode,
            String locationName,
            String title,
            String detail,
            Instant occurredAt,
            String entityType,
            String entityId,
            String targetRoute) {}

    /** Aggregated Action Center response with severity summary counts. */
    public record ActionCenterView(
            int totalCount,
            int highCount,
            int mediumCount,
            int lowCount,
            List<ActionCenterItemView> items) {}

    @Transactional(readOnly = true)
    public ActionCenterView list(
            AccessContext context,
            UUID requestedLocationId,
            InsightType filterType,
            Severity filterSeverity,
            LocalDate from,
            LocalDate to) {
        List<Location> allLocations = locationRepository.findAllByOrderByCodeAsc();
        Map<UUID, Location> locationsById = new LinkedHashMap<>();
        Set<UUID> allIds = new LinkedHashSet<>();
        for (Location loc : allLocations) {
            locationsById.put(loc.getId(), loc);
            allIds.add(loc.getId());
        }

        Set<UUID> scopedLocationIds;
        if (requestedLocationId != null) {
            if (!locationsById.containsKey(requestedLocationId)
                    || (!context.isOwner() && !context.isInScope(requestedLocationId))) {
                throw new NotFoundException(ErrorCodes.NOT_FOUND, "Location not found.");
            }
            scopedLocationIds = Set.of(requestedLocationId);
        } else if (context.isOwner()) {
            scopedLocationIds = allIds;
        } else {
            scopedLocationIds = context.getScopeLocationIds();
        }

        LocalDate today = BusinessTime.today(clock);
        PeriodRange period =
                (from != null && to != null)
                        ? new PeriodRange(from, to)
                        : new PeriodRange(today.minusDays(29), today);

        InsightContext insightContext =
                new InsightContext(
                        context,
                        FinanceVisibility.of(context),
                        scopedLocationIds,
                        period,
                        clock,
                        loadSettings(),
                        readPort);

        Comparator<Insight> order =
                Comparator.comparingInt((Insight i) -> severityRank(i.severity()))
                        .thenComparing(
                                Insight::occurredAt,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(i -> i.type().name())
                        .thenComparing(Insight::title);

        Map<InsightType, List<Insight>> perType = new EnumMap<>(InsightType.class);
        for (InsightRule rule : rules) {
            if (filterType != null && rule.type() != filterType) {
                continue;
            }
            List<Insight> produced = rule.evaluate(insightContext);
            if (produced == null || produced.isEmpty()) {
                continue;
            }
            List<Insight> filtered =
                    produced.stream()
                            .filter(
                                    ins ->
                                            requestedLocationId == null
                                                    || requestedLocationId.equals(ins.locationId()))
                            .sorted(order)
                            .limit(MAX_ITEMS_PER_TYPE)
                            .toList();
            if (!filtered.isEmpty()) {
                perType.merge(
                        rule.type(),
                        new ArrayList<>(filtered),
                        (a, b) -> {
                            a.addAll(b);
                            return a.stream().sorted(order).limit(MAX_ITEMS_PER_TYPE).toList();
                        });
            }
        }

        List<Insight> merged = new ArrayList<>();
        perType.values().forEach(merged::addAll);
        merged.sort(order);

        List<ActionCenterItemView> views = new ArrayList<>();
        int high = 0;
        int med = 0;
        int low = 0;
        for (Insight ins : merged) {
            switch (ins.severity()) {
                case HIGH -> high++;
                case MEDIUM -> med++;
                case LOW -> low++;
            }
            if (filterSeverity != null && ins.severity() != filterSeverity) {
                continue;
            }
            Location loc = ins.locationId() != null ? locationsById.get(ins.locationId()) : null;
            InsightTarget t = ins.target();
            views.add(
                    new ActionCenterItemView(
                            ins.type(),
                            ins.severity(),
                            ins.locationId(),
                            loc != null ? loc.getCode() : null,
                            loc != null ? loc.getName() : null,
                            ins.title(),
                            ins.detail(),
                            ins.occurredAt(),
                            t != null ? t.entityType() : null,
                            t != null ? t.entityId() : null,
                            routeFor(ins.type(), t)));
        }

        return new ActionCenterView(high + med + low, high, med, low, views);
    }

    private InsightSettings loadSettings() {
        return new InsightSettings(
                settingService.get(SettingKey.INVENTORY_DEFAULT_REORDER_POINT, Integer.class),
                settingService.get(SettingKey.THRESHOLD_DEAD_STOCK_DAYS, Integer.class),
                settingService.get(SettingKey.THRESHOLD_MARGIN_DROP_POINTS, BigDecimal.class),
                settingService.get(SettingKey.THRESHOLD_MARGIN_MIN_UNITS, Integer.class),
                settingService.get(
                        SettingKey.THRESHOLD_SUPPLIER_PRICE_RISE_PERCENT, BigDecimal.class),
                settingService.get(SettingKey.THRESHOLD_EXPENSE_GROWTH_PERCENT, BigDecimal.class),
                settingService.get(SettingKey.THRESHOLD_UNCONFIRMED_ORDER_HOURS, Integer.class),
                settingService.get(SettingKey.THRESHOLD_COD_GAP_DAYS, Integer.class),
                settingService.get(SettingKey.PAYMENTS_VERIFICATION_OVERDUE_HOURS, Integer.class));
    }

    private static int severityRank(Severity s) {
        return switch (s) {
            case HIGH -> 0;
            case MEDIUM -> 1;
            case LOW -> 2;
        };
    }

    private static String routeFor(InsightType type, InsightTarget target) {
        return switch (type) {
            case RESTOCK_NOW, DEAD_STOCK, UNUSUAL_ADJUSTMENT -> "/inventory";
            case BELOW_COST_PRICE, MARGIN_DROPPING -> "/reports/products";
            case WEAK_BRANCH -> "/reports/branches";
            case ORDER_FOLLOW_UP, HIGH_REFUSAL_RISK ->
                    target != null && target.entityId() != null
                            ? "/orders/" + target.entityId()
                            : "/orders";
            case COD_GAP, PAYMENT_OVERDUE, REFUND_DUE -> "/payments";
            case SHIPPING_EXCEPTION -> "/shipping";
            case SUPPLIER_PRICE_RISE, SUPPLIER_OVERDUE ->
                    target != null && target.entityId() != null
                            ? "/procurement/suppliers/" + target.entityId()
                            : "/procurement/suppliers";
            case PO_AWAITING_APPROVAL ->
                    target != null && target.entityId() != null
                            ? "/procurement/purchase-orders/" + target.entityId()
                            : "/procurement/purchase-orders";
        };
    }
}
