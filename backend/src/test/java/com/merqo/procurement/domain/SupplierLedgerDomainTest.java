package com.merqo.procurement.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.merqo.common.error.ErrorCodes;
import com.merqo.common.money.Money;
import com.merqo.procurement.domain.PayableAging.AgingSummary;
import com.merqo.procurement.domain.PayableAging.Bucket;
import com.merqo.procurement.domain.PayableAging.LedgerItem;
import com.merqo.procurement.domain.SupplierBalance.Entry;
import com.merqo.procurement.domain.SupplierPaymentRules.ValidatedPayment;

class SupplierLedgerDomainTest {

    @Test
    @DisplayName("LedgerEntryType signs and SupplierBalance payable vs advance")
    void balanceSigns() {
        assertEquals(1, LedgerEntryType.PURCHASE.getSign());
        assertEquals(-1, LedgerEntryType.PAYMENT.getSign());
        assertEquals(1, LedgerEntryType.ADJUSTMENT_DEBIT.getSign());
        assertEquals(-1, LedgerEntryType.ADJUSTMENT_CREDIT.getSign());
        assertEquals(1, LedgerEntryType.OPENING_PAYABLE.getSign());
        assertEquals(-1, LedgerEntryType.OPENING_ADVANCE.getSign());

        SupplierBalance payableBal =
                SupplierBalance.fromEntries(
                        List.of(
                                new Entry(LedgerEntryType.OPENING_PAYABLE, new BigDecimal("500")),
                                new Entry(LedgerEntryType.PURCHASE, new BigDecimal("1000")),
                                new Entry(LedgerEntryType.PAYMENT, new BigDecimal("600"))));
        assertEquals(new BigDecimal("900.00"), payableBal.netBalance().amount());
        assertEquals(new BigDecimal("900.00"), payableBal.payable().amount());
        assertEquals(Money.ZERO, payableBal.advance());

        SupplierBalance advanceBal =
                SupplierBalance.fromEntries(
                        List.of(
                                new Entry(LedgerEntryType.PURCHASE, new BigDecimal("400")),
                                new Entry(LedgerEntryType.PAYMENT, new BigDecimal("650"))));
        assertEquals(new BigDecimal("-250.00"), advanceBal.netBalance().amount());
        assertEquals(Money.ZERO, advanceBal.payable());
        assertEquals(new BigDecimal("250.00"), advanceBal.advance().amount());
    }

    @Nested
    @DisplayName("SupplierPaymentRules")
    class PaymentRulesTests {

        @Test
        @DisplayName("validates every method, reference formatting, PAN guard, and advance note")
        void methodsAndReferences() {
            // CASH allows no reference
            ValidatedPayment cash =
                    SupplierPaymentRules.validate(
                            SupplierPaymentMethod.CASH,
                            new BigDecimal("500"),
                            null,
                            null,
                            Money.of(1000));
            assertEquals(SupplierPaymentMethod.CASH, cash.method());
            assertNull(cash.normalizedReference());
            assertFalse(cash.createsAdvance());

            // Non-cash requires reference and upper-cases it
            for (SupplierPaymentMethod method :
                    List.of(
                            SupplierPaymentMethod.BANK,
                            SupplierPaymentMethod.BKASH,
                            SupplierPaymentMethod.NAGAD,
                            SupplierPaymentMethod.OTHER)) {
                assertEquals(
                        ErrorCodes.PAYMENT_REFERENCE_REQUIRED,
                        assertThrows(
                                        ProcurementRuleException.class,
                                        () ->
                                                SupplierPaymentRules.validate(
                                                        method,
                                                        new BigDecimal("100"),
                                                        " ",
                                                        null,
                                                        Money.of(1000)))
                                .getErrorCode());

                ValidatedPayment ok =
                        SupplierPaymentRules.validate(
                                method, new BigDecimal("100"), " trx-1234 ", null, Money.of(1000));
                assertEquals("TRX-1234", ok.normalizedReference());
            }

            // Invalid reference characters / length
            assertEquals(
                    ErrorCodes.VALIDATION_FAILED,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            SupplierPaymentRules.validate(
                                                    SupplierPaymentMethod.BANK,
                                                    new BigDecimal("100"),
                                                    "AB",
                                                    null,
                                                    Money.of(1000)))
                            .getErrorCode());

            // Card number rejected in reference and note
            assertEquals(
                    ErrorCodes.CARD_NUMBER_REJECTED,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            SupplierPaymentRules.validate(
                                                    SupplierPaymentMethod.BANK,
                                                    new BigDecimal("100"),
                                                    "4111111111111111",
                                                    null,
                                                    Money.of(1000)))
                            .getErrorCode());
            assertEquals(
                    ErrorCodes.CARD_NUMBER_REJECTED,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            SupplierPaymentRules.validate(
                                                    SupplierPaymentMethod.CASH,
                                                    new BigDecimal("100"),
                                                    null,
                                                    "Paid by card 4111-1111-1111-1111",
                                                    Money.of(1000)))
                            .getErrorCode());

            // Payment above payable creates advance and requires note
            assertEquals(
                    ErrorCodes.PAYMENT_NOTE_REQUIRED,
                    assertThrows(
                                    ProcurementRuleException.class,
                                    () ->
                                            SupplierPaymentRules.validate(
                                                    SupplierPaymentMethod.CASH,
                                                    new BigDecimal("1200"),
                                                    null,
                                                    "",
                                                    Money.of(1000)))
                            .getErrorCode());

            ValidatedPayment adv =
                    SupplierPaymentRules.validate(
                            SupplierPaymentMethod.CASH,
                            new BigDecimal("1200"),
                            null,
                            "Advance for next lot",
                            Money.of(1000));
            assertTrue(adv.createsAdvance());
        }
    }

    @Test
    @DisplayName("OpeningBalanceRules enforces owner-only, once, empty ledger, and note")
    void openingBalanceRules() {
        assertEquals(
                ErrorCodes.FORBIDDEN,
                assertThrows(
                                ProcurementRuleException.class,
                                () ->
                                        OpeningBalanceRules.validate(
                                                false,
                                                0,
                                                LedgerEntryType.OPENING_PAYABLE,
                                                new BigDecimal("500"),
                                                "Initial"))
                        .getErrorCode());

        assertEquals(
                ErrorCodes.OPENING_BALANCE_NOT_ALLOWED,
                assertThrows(
                                ProcurementRuleException.class,
                                () ->
                                        OpeningBalanceRules.validate(
                                                true,
                                                1,
                                                LedgerEntryType.OPENING_PAYABLE,
                                                new BigDecimal("500"),
                                                "Initial"))
                        .getErrorCode());

        assertEquals(
                ErrorCodes.REASON_REQUIRED,
                assertThrows(
                                ProcurementRuleException.class,
                                () ->
                                        OpeningBalanceRules.validate(
                                                true,
                                                0,
                                                LedgerEntryType.OPENING_ADVANCE,
                                                new BigDecimal("500"),
                                                "  "))
                        .getErrorCode());

        assertDoesNotThrow(
                () ->
                        OpeningBalanceRules.validate(
                                true,
                                0,
                                LedgerEntryType.OPENING_PAYABLE,
                                new BigDecimal("500"),
                                "Migrated balance"));
    }

    @Nested
    @DisplayName("PayableAging")
    class PayableAgingTests {

        @Test
        @DisplayName("applies credits FIFO, respects terms days, and hits bucket edges 30/31/60/61")
        void fifoAndBucketEdges() {
            // As of 2026-11-20, terms = 10 days
            LocalDate asOf = LocalDate.of(2026, 11, 20);
            List<LedgerItem> items =
                    List.of(
                            // due 2026-09-20 => 61 days overdue (OVERDUE_61_PLUS), 500 -> 200 paid
                            // by 200 credit = 300 unpaid
                            bill("LED-1", 500, LocalDate.of(2026, 9, 10), 1),
                            // due 2026-09-21 => 60 days overdue (OVERDUE_31_60)
                            bill("LED-2", 400, LocalDate.of(2026, 9, 11), 2),
                            // due 2026-10-20 => 31 days overdue (OVERDUE_31_60)
                            bill("LED-3", 100, LocalDate.of(2026, 10, 10), 3),
                            // due 2026-10-21 => 30 days overdue (OVERDUE_1_30)
                            bill("LED-4", 250, LocalDate.of(2026, 10, 11), 4),
                            // due 2026-11-20 => 0 days overdue (NOT_DUE)
                            bill("LED-5", 150, LocalDate.of(2026, 11, 10), 5),
                            credit(LedgerEntryType.PAYMENT, 200, LocalDate.of(2026, 11, 12), 6));

            AgingSummary summary = PayableAging.calculate(items, 10, asOf);
            assertEquals(new BigDecimal("150.00"), summary.notDue().amount());
            assertEquals(new BigDecimal("250.00"), summary.overdue1To30().amount());
            assertEquals(new BigDecimal("500.00"), summary.overdue31To60().amount());
            assertEquals(new BigDecimal("300.00"), summary.overdue61Plus().amount());
            assertEquals(Money.ZERO, summary.unappliedAdvance());
            assertEquals(new BigDecimal("1200.00"), summary.totalPayable().amount());
            assertEquals(LocalDate.of(2026, 9, 10), summary.oldestUnpaidBillDate());
            assertEquals(Bucket.OVERDUE_61_PLUS, summary.unpaidBills().get(0).bucket());
            assertEquals(Bucket.OVERDUE_31_60, summary.unpaidBills().get(1).bucket());
            assertEquals(Bucket.OVERDUE_31_60, summary.unpaidBills().get(2).bucket());
            assertEquals(Bucket.OVERDUE_1_30, summary.unpaidBills().get(3).bucket());
            assertEquals(Bucket.NOT_DUE, summary.unpaidBills().get(4).bucket());
        }

        @Test
        @DisplayName("handles unapplied advance leftover and null terms = 0")
        void advanceLeftoverAndNullTerms() {
            LocalDate asOf = LocalDate.of(2026, 11, 20);
            AgingSummary summary =
                    PayableAging.calculate(
                            List.of(
                                    bill("LED-1", 300, LocalDate.of(2026, 11, 19), 1),
                                    credit(
                                            LedgerEntryType.PAYMENT,
                                            450,
                                            LocalDate.of(2026, 11, 20),
                                            2)),
                            null,
                            asOf);
            assertEquals(Money.ZERO, summary.totalPayable());
            assertEquals(new BigDecimal("150.00"), summary.unappliedAdvance().amount());
            assertEquals(new BigDecimal("-150.00"), summary.netBalance().amount());
            assertNull(summary.oldestUnpaidBillDate());
        }

        @Test
        @DisplayName("uses Asia/Dhaka day boundary (17:59:59 UTC vs 18:00:00 UTC)")
        void dhakaDayBoundary() {
            // Bill entry date 2026-11-19 with null terms (0 days) -> due 2026-11-19.
            LedgerItem bill = bill("LED-1", 100, LocalDate.of(2026, 11, 19), 1);

            // 17:59:59 UTC on 2026-11-19 is 23:59:59 Dhaka on 2026-11-19 (NOT_DUE, 0 days overdue)
            Clock beforeMidnightDhaka =
                    Clock.fixed(Instant.parse("2026-11-19T17:59:59Z"), ZoneOffset.UTC);
            AgingSummary beforeSummary =
                    PayableAging.calculate(List.of(bill), null, beforeMidnightDhaka);
            assertEquals(LocalDate.of(2026, 11, 19), beforeSummary.asOfDate());
            assertEquals(new BigDecimal("100.00"), beforeSummary.notDue().amount());

            // 18:00:00 UTC on 2026-11-19 is 00:00:00 Dhaka on 2026-11-20 (OVERDUE_1_30, 1 day
            // overdue)
            Clock afterMidnightDhaka =
                    Clock.fixed(Instant.parse("2026-11-19T18:00:00Z"), ZoneOffset.UTC);
            AgingSummary afterSummary =
                    PayableAging.calculate(List.of(bill), null, afterMidnightDhaka);
            assertEquals(LocalDate.of(2026, 11, 20), afterSummary.asOfDate());
            assertEquals(new BigDecimal("100.00"), afterSummary.overdue1To30().amount());
        }

        private LedgerItem bill(String num, int amount, LocalDate date, int seq) {
            return new LedgerItem(
                    UUID.randomUUID(),
                    num,
                    LedgerEntryType.PURCHASE,
                    BigDecimal.valueOf(amount),
                    date,
                    Instant.parse("2026-09-01T00:00:00Z").plusSeconds(seq));
        }

        private LedgerItem credit(LedgerEntryType type, int amount, LocalDate date, int seq) {
            return new LedgerItem(
                    UUID.randomUUID(),
                    "LED-C-" + seq,
                    type,
                    BigDecimal.valueOf(amount),
                    date,
                    Instant.parse("2026-09-01T00:00:00Z").plusSeconds(seq));
        }
    }
}
