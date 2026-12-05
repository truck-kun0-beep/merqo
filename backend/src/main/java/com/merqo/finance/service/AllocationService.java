package com.merqo.finance.service;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.LocationType;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.AllocationMethod;
import com.merqo.finance.domain.CostAllocator;
import com.merqo.finance.domain.CostAllocator.AllocationTarget;
import com.merqo.finance.domain.CostAllocator.CustomShare;
import com.merqo.finance.domain.CostEditPolicy;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.persistence.AllocationRuleShareEntity;
import com.merqo.finance.persistence.AllocationRuleShareRepository;
import com.merqo.finance.persistence.AllocationRuleVersionEntity;
import com.merqo.finance.persistence.AllocationRuleVersionRepository;
import com.merqo.finance.service.CostSupport.UserSummary;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUserRepository;

/** Service for central overhead allocation rules and monthly allocation previews. */
@Service
public class AllocationService {

    private final AllocationRuleVersionRepository ruleRepository;
    private final AllocationRuleShareRepository shareRepository;
    private final LocationRepository locationRepository;
    private final CostService costService;
    private final AppUserRepository userRepository;
    private final AuditService auditService;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public AllocationService(
            AllocationRuleVersionRepository ruleRepository,
            AllocationRuleShareRepository shareRepository,
            LocationRepository locationRepository,
            CostService costService,
            AppUserRepository userRepository,
            AuditService auditService,
            JdbcTemplate jdbcTemplate,
            Clock clock) {
        this.ruleRepository = ruleRepository;
        this.shareRepository = shareRepository;
        this.locationRepository = locationRepository;
        this.costService = costService;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    /** Custom percentage share attached to a rule. */
    public record ShareView(
            UUID locationId, String locationCode, String locationName, BigDecimal percent) {}

    /** Allocation target location metadata. */
    public record AllocationTargetLocationView(
            UUID id,
            String code,
            String name,
            LocationType locationType,
            boolean onlineFulfillment) {}

    /** One versioned allocation rule. */
    public record AllocationRuleView(
            UUID id,
            String effectiveMonth,
            AllocationMethod method,
            String note,
            UUID setBy,
            String setByName,
            Instant setAt,
            long seq,
            List<ShareView> shares) {}

    /** Current rule, version history, and eligible target locations. */
    public record AllocationOverviewView(
            AllocationRuleView currentRule,
            List<AllocationRuleView> history,
            List<AllocationTargetLocationView> targets) {}

    /** One location's allocated share of a month's central cost. */
    public record AllocationPreviewRowView(
            UUID locationId,
            String locationCode,
            String locationName,
            BigDecimal netSalesInMonth,
            BigDecimal percent,
            BigDecimal amount) {}

    /** Preview of how a month's central cost splits across targets. */
    public record AllocationPreviewView(
            String month,
            BigDecimal centralTotal,
            AllocationMethod method,
            String ruleEffectiveMonth,
            List<AllocationPreviewRowView> allocations) {}

    /** Share input when configuring a custom percentage allocation rule. */
    public record SaveShareInput(UUID locationId, BigDecimal percent) {}

    /** Request payload to record a new allocation rule version. */
    public record SaveRuleInput(
            String effectiveMonth,
            AllocationMethod method,
            List<SaveShareInput> shares,
            String note) {}

    @Transactional(readOnly = true)
    public AllocationOverviewView getOverview(AccessContext context) {
        CostSupport.requireCompanyVisibility(FinanceVisibility.of(context));

        List<Location> targets = eligibleTargetLocations();
        Map<UUID, Location> locationsById = new HashMap<>();
        for (Location loc : locationRepository.findAll()) {
            locationsById.put(loc.getId(), loc);
        }

        List<AllocationRuleVersionEntity> rules =
                ruleRepository.findAllByOrderByEffectiveMonthDescSeqDesc();
        Map<UUID, List<AllocationRuleShareEntity>> sharesByRuleId = loadSharesByRule(rules);

        Set<UUID> actorIds = new LinkedHashSet<>();
        for (AllocationRuleVersionEntity r : rules) {
            actorIds.add(r.getSetBy());
        }
        Map<UUID, UserSummary> users = CostSupport.loadUserSummaries(userRepository, actorIds);

        List<AllocationRuleView> history =
                rules.stream()
                        .map(
                                r ->
                                        toRuleView(
                                                r,
                                                sharesByRuleId.getOrDefault(r.getId(), List.of()),
                                                locationsById,
                                                users))
                        .toList();

        CostMonth currentMonth = CostMonth.of(BusinessTime.today(clock));
        AllocationRuleView current =
                rules.stream()
                        .filter(r -> !CostMonth.of(r.getEffectiveMonth()).isAfter(currentMonth))
                        .findFirst()
                        .map(
                                r ->
                                        toRuleView(
                                                r,
                                                sharesByRuleId.getOrDefault(r.getId(), List.of()),
                                                locationsById,
                                                users))
                        .orElse(null);

        List<AllocationTargetLocationView> targetViews =
                targets.stream()
                        .map(
                                loc ->
                                        new AllocationTargetLocationView(
                                                loc.getId(),
                                                loc.getCode(),
                                                loc.getName(),
                                                loc.getLocationType(),
                                                loc.isOnlineFulfillment()))
                        .toList();

        return new AllocationOverviewView(current, history, targetViews);
    }

    @Transactional
    public AllocationRuleView saveRule(AccessContext context, SaveRuleInput input) {
        CostEditPolicy.requireFixedEdit(context);

        if (input == null) {
            throw new IllegalArgumentException("Request body must not be null.");
        }
        CostMonth effectiveMonth = CostMonth.parse(input.effectiveMonth());
        AllocationMethod method = input.method();

        List<Location> eligibleTargets = eligibleTargetLocations();
        Set<UUID> validTargetIds = new LinkedHashSet<>();
        Map<UUID, Location> locationsById = new HashMap<>();
        for (Location loc : eligibleTargets) {
            validTargetIds.add(loc.getId());
            locationsById.put(loc.getId(), loc);
        }

        List<CustomShare> customShares =
                input.shares() == null
                        ? List.of()
                        : input.shares().stream()
                                .map(s -> new CustomShare(s.locationId(), s.percent()))
                                .toList();

        CostAllocator.validateRule(method, customShares, validTargetIds);

        Instant now = BusinessTime.now(clock);
        String note = CostSupport.normalizeNote(input.note());
        AllocationRuleVersionEntity savedRule =
                ruleRepository.save(
                        new AllocationRuleVersionEntity(
                                UUID.randomUUID(),
                                effectiveMonth.firstDay(),
                                method,
                                note,
                                context.getUserId(),
                                now));

        List<AllocationRuleShareEntity> savedShares = new ArrayList<>();
        if (method == AllocationMethod.CUSTOM_PERCENT) {
            for (CustomShare share : customShares) {
                savedShares.add(
                        shareRepository.save(
                                new AllocationRuleShareEntity(
                                        UUID.randomUUID(),
                                        savedRule.getId(),
                                        share.locationId(),
                                        share.percent())));
            }
        }

        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("effectiveMonth", effectiveMonth.toString());
        newValues.put("method", method.name());
        if (note != null) {
            newValues.put("note", note);
        }
        if (method == AllocationMethod.CUSTOM_PERCENT) {
            Map<String, BigDecimal> shareSummary = new LinkedHashMap<>();
            for (AllocationRuleShareEntity share : savedShares) {
                Location loc = locationsById.get(share.getLocationId());
                String key = loc != null ? loc.getCode() : share.getLocationId().toString();
                shareSummary.put(key, share.getPercent());
            }
            newValues.put("shares", shareSummary);
        }

        auditService.record(
                new AuditEvent(
                        AuditAction.ALLOCATION_RULE_SET,
                        "ALLOCATION_RULE",
                        savedRule.getId(),
                        null,
                        context.getUserId(),
                        context.getUsername(),
                        Map.of(),
                        newValues,
                        null,
                        null));

        Map<UUID, UserSummary> users =
                Map.of(
                        context.getUserId(),
                        new UserSummary(
                                context.getUserId(), context.getUsername(), context.getUsername()));
        return toRuleView(savedRule, savedShares, locationsById, users);
    }

    @Transactional(readOnly = true)
    public AllocationPreviewView previewMonth(AccessContext context, String rawMonth) {
        CostSupport.requireCompanyVisibility(FinanceVisibility.of(context));

        CostMonth targetMonth =
                rawMonth == null || rawMonth.isBlank()
                        ? CostMonth.of(BusinessTime.today(clock))
                        : CostMonth.parse(rawMonth.trim());

        Money centralTotal = costService.resolveCentralTotalForMonth(targetMonth);
        List<AllocationRuleVersionEntity> applicable =
                ruleRepository.findByEffectiveMonthLessThanEqualOrderByEffectiveMonthDescSeqDesc(
                        targetMonth.firstDay());
        AllocationRuleVersionEntity activeRule = applicable.isEmpty() ? null : applicable.get(0);
        AllocationMethod method =
                activeRule != null ? activeRule.getMethod() : AllocationMethod.EQUAL;

        Map<UUID, BigDecimal> customPercents = new HashMap<>();
        if (activeRule != null && method == AllocationMethod.CUSTOM_PERCENT) {
            for (AllocationRuleShareEntity share :
                    shareRepository.findByRuleId(activeRule.getId())) {
                customPercents.put(share.getLocationId(), share.getPercent());
            }
        }

        List<Location> targets = eligibleTargetLocations();
        Map<UUID, Money> salesByLocation = loadMonthlyNetSalesByLocation(targetMonth);
        List<AllocationTarget> allocTargets =
                targets.stream()
                        .map(
                                loc ->
                                        new AllocationTarget(
                                                loc.getId(),
                                                salesByLocation.getOrDefault(
                                                        loc.getId(), Money.ZERO)))
                        .toList();

        Map<UUID, Money> allocated =
                CostAllocator.allocate(centralTotal, method, allocTargets, customPercents);

        List<AllocationPreviewRowView> rows = new ArrayList<>();
        for (Location loc : targets) {
            Money locSales = salesByLocation.getOrDefault(loc.getId(), Money.ZERO);
            Money amount = allocated.getOrDefault(loc.getId(), Money.ZERO);
            BigDecimal pct = customPercents.get(loc.getId());
            rows.add(
                    new AllocationPreviewRowView(
                            loc.getId(),
                            loc.getCode(),
                            loc.getName(),
                            locSales.amount(),
                            pct,
                            amount.amount()));
        }

        return new AllocationPreviewView(
                targetMonth.toString(),
                centralTotal.amount(),
                method,
                activeRule != null ? CostMonth.of(activeRule.getEffectiveMonth()).toString() : null,
                rows);
    }

    /** Active branches plus the active online-fulfillment warehouse. */
    public List<Location> eligibleTargetLocations() {
        return locationRepository.findByActiveTrueOrderByCodeAsc().stream()
                .filter(
                        loc ->
                                loc.getLocationType() == LocationType.BRANCH
                                        || loc.isOnlineFulfillment())
                .toList();
    }

    private Map<UUID, Money> loadMonthlyNetSalesByLocation(CostMonth month) {
        Date fromDate = Date.valueOf(month.firstDay());
        Date toDate = Date.valueOf(month.lastDay());

        Map<UUID, Money> result = new HashMap<>();

        // POS net sales ex-tax minus POS returns ex-tax (Asia/Dhaka business dates)
        jdbcTemplate.query(
                """
                SELECT s.location_id,
                       COALESCE(SUM(s.total - s.tax_total), 0) AS net_sales
                FROM sales s
                WHERE (s.created_at AT TIME ZONE 'Asia/Dhaka')::date BETWEEN ? AND ?
                GROUP BY s.location_id
                """,
                rs -> {
                    UUID locId = rs.getObject("location_id", UUID.class);
                    Money amt = Money.of(rs.getBigDecimal("net_sales"));
                    result.merge(locId, amt, Money::plus);
                },
                fromDate,
                toDate);

        jdbcTemplate.query(
                """
                SELECT r.location_id,
                       COALESCE(SUM(r.refund_amount), 0) AS returns_total
                FROM sale_returns r
                WHERE (r.created_at AT TIME ZONE 'Asia/Dhaka')::date BETWEEN ? AND ?
                GROUP BY r.location_id
                """,
                rs -> {
                    UUID locId = rs.getObject("location_id", UUID.class);
                    Money amt = Money.of(rs.getBigDecimal("returns_total"));
                    result.merge(locId, amt.negated(), Money::plus);
                },
                fromDate,
                toDate);

        // Online/manual orders recognized at first SHIPPED timestamp
        jdbcTemplate.query(
                """
                SELECT COALESCE(o.fulfillment_location_id, o.location_id) AS loc_id,
                       COALESCE(SUM(o.subtotal - o.discount_total), 0) AS net_order_sales
                FROM orders o
                JOIN (
                    SELECT order_id, MIN(created_at) AS shipped_at
                    FROM order_status_history
                    WHERE to_status = 'SHIPPED'
                    GROUP BY order_id
                ) sh ON sh.order_id = o.id
                WHERE o.status IN ('SHIPPED', 'DELIVERED')
                  AND (sh.shipped_at AT TIME ZONE 'Asia/Dhaka')::date BETWEEN ? AND ?
                GROUP BY COALESCE(o.fulfillment_location_id, o.location_id)
                """,
                rs -> {
                    UUID locId = rs.getObject("loc_id", UUID.class);
                    Money amt = Money.of(rs.getBigDecimal("net_order_sales"));
                    result.merge(locId, amt, Money::plus);
                },
                fromDate,
                toDate);

        // Clamp negative location sales to 0.00 before weighting
        result.replaceAll((k, v) -> v.isNegative() ? Money.ZERO : v);
        return result;
    }

    private Map<UUID, List<AllocationRuleShareEntity>> loadSharesByRule(
            List<AllocationRuleVersionEntity> rules) {
        Map<UUID, List<AllocationRuleShareEntity>> map = new HashMap<>();
        if (rules.isEmpty()) {
            return map;
        }
        List<UUID> ruleIds = rules.stream().map(AllocationRuleVersionEntity::getId).toList();
        for (AllocationRuleShareEntity share : shareRepository.findByRuleIdIn(ruleIds)) {
            map.computeIfAbsent(share.getRuleId(), k -> new ArrayList<>()).add(share);
        }
        return map;
    }

    private static AllocationRuleView toRuleView(
            AllocationRuleVersionEntity entity,
            List<AllocationRuleShareEntity> shares,
            Map<UUID, Location> locationsById,
            Map<UUID, UserSummary> users) {
        UserSummary actor = users.get(entity.getSetBy());
        List<ShareView> shareViews =
                shares.stream()
                        .map(
                                s -> {
                                    Location loc = locationsById.get(s.getLocationId());
                                    return new ShareView(
                                            s.getLocationId(),
                                            loc != null ? loc.getCode() : null,
                                            loc != null ? loc.getName() : null,
                                            s.getPercent());
                                })
                        .sorted(
                                (a, b) -> {
                                    String ca = a.locationCode() != null ? a.locationCode() : "";
                                    String cb = b.locationCode() != null ? b.locationCode() : "";
                                    return ca.compareTo(cb);
                                })
                        .toList();
        return new AllocationRuleView(
                entity.getId(),
                CostMonth.of(entity.getEffectiveMonth()).toString(),
                entity.getMethod(),
                entity.getNote(),
                entity.getSetBy(),
                actor != null ? actor.fullName() : null,
                entity.getSetAt(),
                entity.getSeq(),
                shareViews);
    }
}
