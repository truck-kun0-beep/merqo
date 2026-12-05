package com.merqo.finance.service.rules;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.merqo.access.Permission;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.policy.Insight;
import com.merqo.finance.domain.policy.InsightContext;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightTarget;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.finance.service.ActionCenterReadPort;
import com.merqo.finance.service.ActionCenterReadPort.PoApprovalRow;
import com.merqo.finance.service.ActionCenterReadPort.SupplierPriceRiseRow;
import com.merqo.finance.service.FinanceDrilldownRepository;
import com.merqo.finance.service.FinanceDrilldownRepository.SupplierDebtRow;
import com.merqo.procurement.domain.SupplierPriceRisePolicy;

/** Procurement, supplier cost, overdue payable, and PO approval Action Center rules. */
public final class ProcurementInsightRules {

    private ProcurementInsightRules() {}

    @Component
    public static class SupplierPriceRiseRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.SUPPLIER_PRICE_RISE;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            boolean hasSupplierView =
                    context.accessContext().isOwner()
                            || context.accessContext().can(Permission.SUPPLIER_VIEW);
            Set<UUID> costLocs = context.visibility().costLocations(context.scopedLocationIds());
            if (!hasSupplierView || costLocs.isEmpty()) {
                return List.of();
            }

            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            BigDecimal threshold = context.settings().supplierPriceRisePercent();
            List<Insight> out = new ArrayList<>();
            for (SupplierPriceRiseRow r : port.findSupplierPriceRises(costLocs)) {
                if (!SupplierPriceRisePolicy.isPriceRise(r.changePercent(), threshold)) {
                    continue;
                }
                Severity sev =
                        r.changePercent().compareTo(threshold.multiply(BigDecimal.valueOf(2))) >= 0
                                ? Severity.HIGH
                                : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.destinationLocationId(),
                                "Supplier price rise: " + r.supplierName(),
                                "%s raised %s (%s) cost by %s%% (৳%s -> ৳%s)."
                                        .formatted(
                                                r.supplierName(),
                                                r.productName(),
                                                r.sku(),
                                                r.changePercent().toPlainString(),
                                                r.prevCost().setScale(2, RoundingMode.HALF_UP),
                                                r.latestCost().setScale(2, RoundingMode.HALF_UP)),
                                r.receivedAt(),
                                new InsightTarget("SUPPLIER", r.supplierId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class SupplierOverdueRule implements InsightRule {
        private final FinanceDrilldownRepository drilldownRepository;

        public SupplierOverdueRule(FinanceDrilldownRepository drilldownRepository) {
            this.drilldownRepository = drilldownRepository;
        }

        @Override
        public InsightType type() {
            return InsightType.SUPPLIER_OVERDUE;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            if (!context.accessContext().isOwner()
                    && !context.accessContext().can(Permission.SUPPLIER_VIEW)) {
                return List.of();
            }
            LocalDate today = BusinessTime.today(context.clock());
            List<Insight> out = new ArrayList<>();
            for (SupplierDebtRow r : drilldownRepository.fetchSupplierDebts()) {
                if (r.netBalance() == null
                        || r.netBalance().signum() <= 0
                        || r.oldestPurchaseDate() == null) {
                    continue;
                }
                int termsDays = r.paymentTermsDays() != null ? r.paymentTermsDays() : 30;
                LocalDate dueDate = r.oldestPurchaseDate().plusDays(termsDays);
                if (!today.isAfter(dueDate)) {
                    continue;
                }
                long overdueDays = ChronoUnit.DAYS.between(dueDate, today);
                Severity sev = overdueDays > 14 ? Severity.HIGH : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                null,
                                "Supplier payable overdue: " + r.supplierName(),
                                "%s balance of ৳%s is %d days past due (%d-day terms)."
                                        .formatted(
                                                r.supplierName(),
                                                r.netBalance().setScale(2, RoundingMode.HALF_UP),
                                                overdueDays,
                                                termsDays),
                                BusinessTime.startOfBusinessDay(dueDate),
                                new InsightTarget("SUPPLIER", r.supplierId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class PoAwaitingApprovalRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.PO_AWAITING_APPROVAL;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            if (!context.accessContext().isOwner()
                    && !context.accessContext().can(Permission.PO_APPROVE)) {
                return List.of();
            }
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            List<Insight> out = new ArrayList<>();
            for (PoApprovalRow r : port.findPosAwaitingApproval(context.scopedLocationIds())) {
                out.add(
                        new Insight(
                                type(),
                                Severity.MEDIUM,
                                r.destinationLocationId(),
                                "PO awaiting approval: " + r.poNumber(),
                                "%s from %s (%d lines) is in DRAFT status waiting for approval."
                                        .formatted(r.poNumber(), r.supplierName(), r.lineCount()),
                                r.createdAt(),
                                new InsightTarget("PURCHASE_ORDER", r.poId().toString())));
            }
            return out;
        }
    }
}
