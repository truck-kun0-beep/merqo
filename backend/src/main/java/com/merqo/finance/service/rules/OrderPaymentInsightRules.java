package com.merqo.finance.service.rules;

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
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.policy.Insight;
import com.merqo.finance.domain.policy.InsightContext;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightTarget;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.finance.domain.policy.OrderFollowUpPolicy;
import com.merqo.finance.domain.policy.Severity;
import com.merqo.finance.service.ActionCenterReadPort;
import com.merqo.finance.service.ActionCenterReadPort.CodGapRow;
import com.merqo.finance.service.ActionCenterReadPort.OrderFollowUpRow;
import com.merqo.finance.service.ActionCenterReadPort.PaymentOverdueRow;
import com.merqo.finance.service.ActionCenterReadPort.RefundDueRow;
import com.merqo.finance.service.ActionCenterReadPort.RefusalRiskRow;
import com.merqo.finance.service.ActionCenterReadPort.ShippingExceptionRow;
import com.merqo.payments.domain.CodGapPolicy;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;

/** Orders, payments, shipping, refunds, and COD Action Center rules. */
public final class OrderPaymentInsightRules {

    private OrderPaymentInsightRules() {}

    @Component
    public static class OrderFollowUpRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.ORDER_FOLLOW_UP;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.ORDER_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int hours = context.settings().unconfirmedOrderHours();
            List<Insight> out = new ArrayList<>();
            for (OrderFollowUpRow r : port.findOrderFollowUps(locs)) {
                if (!OrderFollowUpPolicy.needsFollowUp(
                        r.status(), r.createdAt(), r.followUpAt(), hours, context.clock())) {
                    continue;
                }
                long ageHours =
                        ChronoUnit.HOURS.between(r.createdAt(), BusinessTime.now(context.clock()));
                Severity sev = ageHours >= hours * 2L ? Severity.HIGH : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.locationId(),
                                "Follow up order: " + r.orderNumber(),
                                "%s for %s has been waiting %dh (%s)."
                                        .formatted(
                                                r.orderNumber(),
                                                r.customerName(),
                                                Math.max(0, ageHours),
                                                r.status().name()),
                                r.createdAt(),
                                new InsightTarget("ORDER", r.orderId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class HighRefusalRiskRule implements InsightRule {
        private final SettingService settingService;

        public HighRefusalRiskRule(SettingService settingService) {
            this.settingService = settingService;
        }

        @Override
        public InsightType type() {
            return InsightType.HIGH_REFUSAL_RISK;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.ORDER_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int minCount =
                    settingService.get(SettingKey.THRESHOLD_REFUSAL_RISK_COUNT, Integer.class);
            List<Insight> out = new ArrayList<>();
            for (RefusalRiskRow r : port.findHighRefusalRiskOrders(locs, minCount)) {
                out.add(
                        new Insight(
                                type(),
                                Severity.HIGH,
                                r.locationId(),
                                "High refusal risk: " + r.orderNumber(),
                                "Phone %s on open order %s has %d prior refused/returned orders."
                                        .formatted(
                                                r.phoneNormalized(),
                                                r.orderNumber(),
                                                r.priorRefusals()),
                                r.createdAt(),
                                new InsightTarget("ORDER", r.orderId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class CodGapRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.COD_GAP;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs;
            if (context.accessContext().isOwner()
                    || context.accessContext().can(Permission.COD_SETTLEMENT_MANAGE)) {
                locs = context.scopedLocationIds();
            } else {
                locs =
                        InventoryInsightRules.filterLocationsByPermission(
                                context, Permission.PAYMENT_VIEW);
            }
            if (locs.isEmpty()) return List.of();

            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int gapDays = context.settings().codGapDays();
            LocalDate today = BusinessTime.today(context.clock());
            List<Insight> out = new ArrayList<>();
            for (CodGapRow r : port.findCodGaps(locs)) {
                Money gap = Money.of(r.gapAmount());
                if (!CodGapPolicy.hasGap(gap, r.earliestCollectedOn(), gapDays, context.clock())) {
                    continue;
                }
                long days = ChronoUnit.DAYS.between(r.earliestCollectedOn(), today);
                Severity sev = days >= gapDays * 2L ? Severity.HIGH : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.locationId(),
                                "Unsettled COD gap: " + r.orderNumber(),
                                "৳%s collected via %s on %s still pending courier settlement (%d days)."
                                        .formatted(
                                                gap.amount(), r.courier(), r.orderNumber(), days),
                                BusinessTime.startOfBusinessDay(r.earliestCollectedOn()),
                                new InsightTarget("ORDER", r.orderId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class PaymentOverdueRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.PAYMENT_OVERDUE;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.PAYMENT_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int overdueHours = context.settings().paymentVerificationOverdueHours();
            Instant olderThan =
                    BusinessTime.now(context.clock()).minus(overdueHours, ChronoUnit.HOURS);
            List<Insight> out = new ArrayList<>();
            for (PaymentOverdueRow r : port.findOverdueUnverifiedPayments(locs, olderThan)) {
                out.add(
                        new Insight(
                                type(),
                                Severity.HIGH,
                                r.locationId(),
                                "Payment verification overdue: " + r.orderNumber(),
                                "Payment %s (৳%s) on %s has awaited verification for over %d hours."
                                        .formatted(
                                                r.paymentNumber(),
                                                r.amount().setScale(2, RoundingMode.HALF_UP),
                                                r.orderNumber(),
                                                overdueHours),
                                r.recordedAt(),
                                new InsightTarget("ORDER", r.orderId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class ShippingExceptionRule implements InsightRule {
        private final SettingService settingService;

        public ShippingExceptionRule(SettingService settingService) {
            this.settingService = settingService;
        }

        @Override
        public InsightType type() {
            return InsightType.SHIPPING_EXCEPTION;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> locs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.SHIPMENT_VIEW);
            if (locs.isEmpty()) return List.of();
            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            int staleDays = settingService.get(SettingKey.SHIPPING_STALE_DAYS, Integer.class);
            Instant staleBefore =
                    BusinessTime.now(context.clock()).minus(staleDays, ChronoUnit.DAYS);
            List<Insight> out = new ArrayList<>();
            for (ShippingExceptionRow r : port.findShippingExceptions(locs, staleBefore)) {
                Severity sev =
                        ("DELIVERY_FAILED".equals(r.rawStatus())
                                        || "ON_HOLD".equals(r.rawStatus())
                                        || "REFUSED".equals(r.rawStatus()))
                                ? Severity.HIGH
                                : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.locationId(),
                                "Shipping exception: " + r.shipmentNumber(),
                                "%s parcel %s (%s) on order %s needs shipping attention (%s)."
                                        .formatted(
                                                r.courier(),
                                                r.shipmentNumber(),
                                                r.rawStatus(),
                                                r.orderNumber(),
                                                r.rawStatus()),
                                r.lastEventAt(),
                                new InsightTarget("SHIPMENT", r.shipmentId().toString())));
            }
            return out;
        }
    }

    @Component
    public static class RefundDueRule implements InsightRule {
        @Override
        public InsightType type() {
            return InsightType.REFUND_DUE;
        }

        @Override
        public List<Insight> evaluate(InsightContext context) {
            Set<UUID> payLocs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.PAYMENT_VIEW);
            Set<UUID> refLocs =
                    InventoryInsightRules.filterLocationsByPermission(
                            context, Permission.REFUND_APPROVE);
            Set<UUID> locs = new LinkedHashSet<>(payLocs);
            locs.addAll(refLocs);
            if (locs.isEmpty()) return List.of();

            ActionCenterReadPort port = (ActionCenterReadPort) context.readPort();
            List<Insight> out = new ArrayList<>();
            for (RefundDueRow r : port.findPendingRefunds(locs)) {
                Severity sev = "APPROVED".equals(r.status()) ? Severity.HIGH : Severity.MEDIUM;
                out.add(
                        new Insight(
                                type(),
                                sev,
                                r.locationId(),
                                "Refund due: " + r.refundNumber(),
                                "Refund %s for ৳%s on order %s is %s."
                                        .formatted(
                                                r.refundNumber(),
                                                r.amount().setScale(2, RoundingMode.HALF_UP),
                                                r.orderNumber(),
                                                "APPROVED".equals(r.status())
                                                        ? "approved and awaiting payout"
                                                        : "pending approval"),
                                r.requestedAt(),
                                new InsightTarget("ORDER", r.orderId().toString())));
            }
            return out;
        }
    }
}
