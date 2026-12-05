package com.merqo.finance.service.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.merqo.access.Permission;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.policy.DeadStockPolicy;
import com.merqo.finance.domain.policy.Insight;
import com.merqo.finance.domain.policy.InsightContext;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightTarget;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.finance.service.ActionCenterReadPort;
import com.merqo.finance.service.ActionCenterReadPort.BelowCostVariantRow;
import com.merqo.finance.service.ActionCenterReadPort.InspectionWriteOffFlagRow;
import com.merqo.finance.service.ActionCenterReadPort.LowStockRow;
import com.merqo.finance.service.ActionCenterReadPort.UnusualAdjustmentRow;
import com.merqo.finance.service.FinanceDrilldownRepository;
import com.merqo.finance.service.FinanceDrilldownRepository.VariantStockItemRow;
import com.merqo.inventory.domain.LowStockPolicy;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/** Inventory, stock health, shrinkage, and pricing Action Center rules. */
public final class InventoryInsightRules {

    private InventoryInsightRules() {}

    static Set<UUID> filterLocationsByPermission(InsightContext context, Permission permission) {
        if (context.accessContext().isOwner()) {
            return context.scopedLocationIds();
        }
        Set<UUID> permitted = context.accessContext().visibleLocationIds(permission);
        Set<UUID> intersection = new LinkedHashSet<>();
        for (UUID id : context.scopedLocationIds()) {
            if (permitted.contains(id)) {
                intersection.add(id);
            }
        }
        return intersection;
    }

    @Component
    public static class RestockNowRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.RESTOCK_NOW;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs = filterLocationsByPermission(context, Permission.INVENTORY_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int defaultReorder = context.settings().defaultReorderPoint();
            List<LowStockRow> rows = port.findLowStock(locs, defaultReorder);
            List<Insight> out = new ArrayList<>();
            for (LowStockRow r : rows) {
                if (!LowStockPolicy.isLowStock(r.onHand(), r.reorderPoint(), defaultReorder)) {
                    continue;
                }
                Severity sev = r.onHand() <= 0 ? Severity.HIGH : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.locationId(),
                                "Restock needed: " + r.sku(),
                                "%s (%s) at %s has %d on hand (reorder point %d)."
                                        .formatted(
                                                r.productName(),
                                                r.sku(),
                                                r.locationCode(),
                                                r.onHand(),
                                                r.reorderPoint()),
                                r.updatedAt() != null
                                        ? r.updatedAt()
                                        : BusinessTime.now(context.clock()),
                                new InsightTarget("VARIANT", r.variantId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class DeadStockRule implements InsightRule {
        private final FinanceDrilldownRepository drilldownRepository;

        public DeadStockRule(FinanceDrilldownRepository drilldownRepository) {
            this.drilldownRepository = drilldownRepository;
        }

        @Override
        public InsightType type() {
            return InsightType.DEAD_STOCK;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs = filterLocationsByPermission(context, Permission.INVENTORY_VIEW);
            if (locs.isEmpty()) return List.of();
            LocalDate today = BusinessTime.today(context.clock());
            int deadDays = context.settings().deadStockDays();
            List<VariantStockItemRow> items =
                    drilldownRepository.fetchVariantStockItems(
                            locs, today, context.settings().defaultReorderPoint());
            List<Insight> out = new ArrayList<>();
            for (VariantStockItemRow item : items) {
                LocalDate lastActivity =
                        item.lastSoldDate() != null
                                ? item.lastSoldDate()
                                : item.oldestMovementDate();
                if (!DeadStockPolicy.isDeadStock(
                        item.onHand(),
                        lastActivity,
                        item.oldestMovementDate(),
                        deadDays,
                        context.clock())) {
                    continue;
                }
                long idleDays =
                        lastActivity != null
                                ? ChronoUnit.DAYS.between(lastActivity, today)
                                : deadDays;
                Severity sev = idleDays >= deadDays * 2L ? Severity.MEDIUM : Severity.LOW;
                String detail;
                if (context.visibility().canSeeCosts(item.locationId())
                        && item.currentUnitCost() != null) {
                    BigDecimal tiedUp =
                            item.currentUnitCost()
                                    .multiply(BigDecimal.valueOf(item.onHand()))
                                    .setScale(2, RoundingMode.HALF_UP);
                    detail =
                            "%s (%s) at %s has %d units idle for %d days (৳%s tied up at cost)."
                                    .formatted(
                                            item.productName(),
                                            item.sku(),
                                            item.locationCode(),
                                            item.onHand(),
                                            idleDays,
                                            tiedUp.toPlainString());
                } else {
                    detail =
                            "%s (%s) at %s has %d units idle for %d days."
                                    .formatted(
                                            item.productName(),
                                            item.sku(),
                                            item.locationCode(),
                                            item.onHand(),
                                            idleDays);
                }
                Instant occurredAt =
                        BusinessTime.startOfBusinessDay(
                                lastActivity != null ? lastActivity : today);
                out.add(
                        new Insight(
                                type(),
                                sev,
                                item.locationId(),
                                "Dead stock: " + item.sku(),
                                detail,
                                occurredAt,
                                new InsightTarget("VARIANT", item.variantId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class UnusualAdjustmentRule implements InsightRule {
        private final SettingService settingService;

        public UnusualAdjustmentRule(SettingService settingService) {
            this.settingService = settingService;
        }

        @Override
        public InsightType type() {
            return InsightType.UNUSUAL_ADJUSTMENT;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs = filterLocationsByPermission(context, Permission.INVENTORY_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            Instant since = BusinessTime.now(context.clock()).minus(30, ChronoUnit.DAYS);
            BigDecimal threshold =
                    settingService.get(
                            SettingKey.THRESHOLD_UNUSUAL_ADJUSTMENT_VALUE, BigDecimal.class);
            List<Insight> out = new ArrayList<>();

            for (UnusualAdjustmentRow adj : port.findFlaggedAdjustments(locs, since)) {
                boolean showVal =
                        context.visibility().canSeeCosts(adj.locationId())
                                || context.accessContext()
                                        .can(Permission.PRICE_EDIT, adj.locationId());
                String detail =
                        showVal
                                ? "Adjustment %s (%s) flagged with value ৳%s at cost."
                                        .formatted(
                                                adj.number(),
                                                adj.reason(),
                                                adj.totalValueAtCost()
                                                        .setScale(2, RoundingMode.HALF_UP))
                                : "Adjustment %s (%s) exceeded the unusual stock adjustment threshold."
                                        .formatted(adj.number(), adj.reason());
                out.add(
                        new Insight(
                                type(),
                                Severity.HIGH,
                                adj.locationId(),
                                "Unusual stock adjustment: " + adj.number(),
                                detail,
                                adj.createdAt(),
                                new InsightTarget(
                                        "INVENTORY_ADJUSTMENT", adj.adjustmentId().toString())));
            }

            for (InspectionWriteOffFlagRow w :
                    port.findUnusualInspectionWriteOffs(locs, since, threshold)) {
                boolean showVal =
                        context.visibility().canSeeCosts(w.locationId())
                                || context.accessContext()
                                        .can(Permission.PRICE_EDIT, w.locationId());
                String detail =
                        showVal
                                ? "Wrote off %d unit(s) of %s (%s) worth ৳%s at cost."
                                        .formatted(
                                                w.quantity(),
                                                w.productName(),
                                                w.sku(),
                                                w.valueAtCost().setScale(2, RoundingMode.HALF_UP))
                                : "Wrote off %d unit(s) of %s (%s) from inspection."
                                        .formatted(w.quantity(), w.productName(), w.sku());
                out.add(
                        new Insight(
                                type(),
                                Severity.HIGH,
                                w.locationId(),
                                "Large inspection write-off: " + w.sku(),
                                detail,
                                w.createdAt(),
                                new InsightTarget("VARIANT", w.variantId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class BelowCostPriceRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.BELOW_COST_PRICE;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            boolean canSeeCost =
                    context.accessContext().isOwner()
                            || !context.accessContext()
                                    .visibleLocationIds(Permission.COST_VIEW)
                                    .isEmpty()
                            || !context.accessContext()
                                    .visibleLocationIds(Permission.PRICE_EDIT)
                                    .isEmpty();
            if (!canSeeCost) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            List<BelowCostVariantRow> rows = port.findBelowCostVariants();
            List<Insight> out = new ArrayList<>();
            for (BelowCostVariantRow r : rows) {
                BigDecimal loss =
                        r.currentCost()
                                .subtract(r.sellingPrice())
                                .setScale(2, RoundingMode.HALF_UP);
                out.add(
                        new Insight(
                                type(),
                                Severity.HIGH,
                                null,
                                "Selling below cost: " + r.sku(),
                                "%s (%s) selling price ৳%s is below cost ৳%s (-৳%s/unit)."
                                        .formatted(
                                                r.productName(),
                                                r.sku(),
                                                r.sellingPrice().setScale(2, RoundingMode.HALF_UP),
                                                r.currentCost().setScale(2, RoundingMode.HALF_UP),
                                                loss),
                                r.costUpdatedAt() != null
                                        ? r.costUpdatedAt()
                                        : BusinessTime.now(context.clock()),
                                new InsightTarget("VARIANT", r.variantId().toString())));
            }
            return out;
        }
    }
}
