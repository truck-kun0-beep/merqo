package com.merqo.procurement.domain;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;

/**
 * Pure Java FIFO payables aging calculator in Asia/Dhaka business dates.
 *
 * <p>Responsibility: treat {@code PURCHASE}, {@code ADJUSTMENT_DEBIT}, and {@code OPENING_PAYABLE}
 * entries as bills due at {@code entryDate + paymentTermsDays}, apply all credits ({@code PAYMENT},
 * {@code ADJUSTMENT_CREDIT}, {@code OPENING_ADVANCE}) to the oldest-due bills first, and bucket
 * remaining unpaid bills as of the Dhaka date read from a {@link Clock}.
 *
 * <p>OOP concept: <b>Pure Function &amp; Value Object</b> — deterministic aging calculation driven
 * by an injected {@link Clock} for Dhaka day-boundary testability.
 */
public final class PayableAging {

    private PayableAging() {
        // Utility class: not meant to be instantiated.
    }

    /** Aging buckets relative to the bill due date and current Asia/Dhaka date. */
    public enum Bucket {
        NOT_DUE,
        OVERDUE_1_30,
        OVERDUE_31_60,
        OVERDUE_61_PLUS
    }

    /**
     * Ledger entry input for aging calculation.
     *
     * @param entryId unique entry id
     * @param entryNumber human-readable ledger entry number (nullable)
     * @param type ledger entry type
     * @param amount positive amount
     * @param entryDate Asia/Dhaka business date of the entry
     * @param createdAt creation timestamp for deterministic tie-breaking
     */
    public record LedgerItem(
            UUID entryId,
            String entryNumber,
            LedgerEntryType type,
            BigDecimal amount,
            LocalDate entryDate,
            Instant createdAt) {}

    /**
     * Unpaid portion of a single bill after FIFO credit allocation.
     *
     * @param entryId bill entry id
     * @param entryNumber bill entry number
     * @param entryDate bill Asia/Dhaka entry date
     * @param dueDate bill due date ({@code entryDate + paymentTermsDays})
     * @param originalAmount original bill amount
     * @param unpaidAmount remaining unpaid amount (&gt; 0)
     * @param daysOverdue days past due as of the valuation date (&lt;= 0 means not due)
     * @param bucket aging bucket
     */
    public record UnpaidBill(
            UUID entryId,
            String entryNumber,
            LocalDate entryDate,
            LocalDate dueDate,
            Money originalAmount,
            Money unpaidAmount,
            long daysOverdue,
            Bucket bucket) {}

    /**
     * Derived aging breakdown for one supplier as of {@code asOfDate}.
     *
     * @param asOfDate Asia/Dhaka evaluation date
     * @param notDue unpaid amount not yet past due
     * @param overdue1To30 unpaid amount 1 to 30 days overdue
     * @param overdue31To60 unpaid amount 31 to 60 days overdue
     * @param overdue61Plus unpaid amount 61 or more days overdue
     * @param unappliedAdvance credit remaining after settling every bill
     * @param unpaidBills per-bill unpaid breakdown, oldest-due first
     */
    public record AgingSummary(
            LocalDate asOfDate,
            Money notDue,
            Money overdue1To30,
            Money overdue31To60,
            Money overdue61Plus,
            Money unappliedAdvance,
            List<UnpaidBill> unpaidBills) {

        /** Total overdue payable across the three overdue buckets. */
        public Money totalOverdue() {
            return overdue1To30.plus(overdue31To60).plus(overdue61Plus);
        }

        /** Total unpaid payable across all four aging buckets. */
        public Money totalPayable() {
            return notDue.plus(totalOverdue());
        }

        /** Signed net balance ({@code totalPayable - unappliedAdvance}). */
        public Money netBalance() {
            return totalPayable().minus(unappliedAdvance);
        }

        /** Entry date of the oldest unpaid bill, or {@code null} when nothing is owed. */
        public LocalDate oldestUnpaidBillDate() {
            return unpaidBills.isEmpty() ? null : unpaidBills.get(0).entryDate();
        }
    }

    /**
     * Calculates supplier payables aging using the Asia/Dhaka date from {@code clock}.
     *
     * @param entries all ledger entries for the supplier
     * @param paymentTermsDays supplier payment terms in days ({@code null} treated as 0)
     * @param clock injected clock for Dhaka business date
     * @return immutable {@link AgingSummary}
     */
    public static AgingSummary calculate(
            List<LedgerItem> entries, Integer paymentTermsDays, Clock clock) {
        Objects.requireNonNull(clock, "Clock must not be null.");
        return calculate(entries, paymentTermsDays, BusinessTime.today(clock));
    }

    /**
     * Calculates supplier payables aging as of an explicit Asia/Dhaka date.
     *
     * @param entries all ledger entries for the supplier
     * @param paymentTermsDays supplier payment terms in days ({@code null} treated as 0)
     * @param asOfDhakaDate evaluation date in Asia/Dhaka
     * @return immutable {@link AgingSummary}
     */
    public static AgingSummary calculate(
            List<LedgerItem> entries, Integer paymentTermsDays, LocalDate asOfDhakaDate) {
        Objects.requireNonNull(entries, "Entries must not be null.");
        Objects.requireNonNull(asOfDhakaDate, "Evaluation date must not be null.");
        int terms = paymentTermsDays == null ? 0 : Math.max(0, paymentTermsDays);

        record BillWithDue(LedgerItem item, LocalDate dueDate, Money amount) {}
        List<BillWithDue> bills = new ArrayList<>();
        Money totalCredits = Money.ZERO;

        for (LedgerItem entry : entries) {
            Objects.requireNonNull(entry, "Entry must not be null.");
            Objects.requireNonNull(entry.type(), "Entry type must not be null.");
            Money positive = Money.of(entry.amount());
            if (entry.type().isBill()) {
                Objects.requireNonNull(entry.entryDate(), "Bill entry date must not be null.");
                LocalDate due = entry.entryDate().plusDays(terms);
                bills.add(new BillWithDue(entry, due, positive));
            } else {
                totalCredits = totalCredits.plus(positive);
            }
        }

        bills.sort(
                Comparator.comparing(BillWithDue::dueDate)
                        .thenComparing(b -> b.item().entryDate())
                        .thenComparing(
                                b ->
                                        b.item().createdAt() == null
                                                ? Instant.EPOCH
                                                : b.item().createdAt())
                        .thenComparing(
                                b ->
                                        b.item().entryId() == null
                                                ? new UUID(0L, 0L)
                                                : b.item().entryId()));

        Money remainingCredit = totalCredits;
        Money notDue = Money.ZERO;
        Money overdue1To30 = Money.ZERO;
        Money overdue31To60 = Money.ZERO;
        Money overdue61Plus = Money.ZERO;
        List<UnpaidBill> unpaidBills = new ArrayList<>();

        for (BillWithDue bill : bills) {
            Money applied = remainingCredit.min(bill.amount());
            Money unpaid = bill.amount().minus(applied);
            remainingCredit = remainingCredit.minus(applied);

            if (!unpaid.isZero()) {
                long daysOverdue = ChronoUnit.DAYS.between(bill.dueDate(), asOfDhakaDate);
                Bucket bucket = classifyBucket(daysOverdue);
                switch (bucket) {
                    case NOT_DUE -> notDue = notDue.plus(unpaid);
                    case OVERDUE_1_30 -> overdue1To30 = overdue1To30.plus(unpaid);
                    case OVERDUE_31_60 -> overdue31To60 = overdue31To60.plus(unpaid);
                    case OVERDUE_61_PLUS -> overdue61Plus = overdue61Plus.plus(unpaid);
                }
                unpaidBills.add(
                        new UnpaidBill(
                                bill.item().entryId(),
                                bill.item().entryNumber(),
                                bill.item().entryDate(),
                                bill.dueDate(),
                                bill.amount(),
                                unpaid,
                                daysOverdue,
                                bucket));
            }
        }

        return new AgingSummary(
                asOfDhakaDate,
                notDue,
                overdue1To30,
                overdue31To60,
                overdue61Plus,
                remainingCredit,
                List.copyOf(unpaidBills));
    }

    private static Bucket classifyBucket(long daysOverdue) {
        if (daysOverdue <= 0) {
            return Bucket.NOT_DUE;
        }
        if (daysOverdue <= 30) {
            return Bucket.OVERDUE_1_30;
        }
        if (daysOverdue <= 60) {
            return Bucket.OVERDUE_31_60;
        }
        return Bucket.OVERDUE_61_PLUS;
    }
}
