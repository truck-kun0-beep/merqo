package com.merqo.finance.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.merqo.access.AccessContext;
import com.merqo.access.AccountType;
import com.merqo.access.EffectivePermissions;
import com.merqo.access.Permission;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.finance.domain.EffectiveCostResolver.CostSource;
import com.merqo.finance.domain.EffectiveCostResolver.EffectiveCost;
import com.merqo.finance.domain.EffectiveCostResolver.EntryVersion;
import com.merqo.finance.domain.EffectiveCostResolver.ScheduleVersion;

/**
 * Pure unit tests for {@link EffectiveCostResolver}, {@link CostEditPolicy}, {@link CostProrator},
 * and {@link CostAllocator}.
 */
class CostDomainTest {

    @Test
    @DisplayName(
            "EffectiveCostResolver applies forward schedules, entries override, 0 ends, seq breaks ties")
    void effectiveCostResolverPrecedence() {
        CostMonth oct = CostMonth.parse("2026-10");
        CostMonth nov = CostMonth.parse("2026-11");
        CostMonth dec = CostMonth.parse("2026-12");
        CostMonth jan = CostMonth.parse("2027-01");

        List<ScheduleVersion> schedules =
                List.of(
                        new ScheduleVersion(oct, Money.of(50_000), 1),
                        new ScheduleVersion(dec, Money.of(55_000), 2),
                        new ScheduleVersion(jan, Money.ZERO, 3));
        List<EntryVersion> entries = List.of(new EntryVersion(nov, Money.of(52_000), 10));

        // Oct: schedule effective Oct (50,000, unconfirmed)
        EffectiveCost resOct = EffectiveCostResolver.resolve(oct, entries, schedules);
        assertEquals(Money.of(50_000), resOct.amount());
        assertEquals(CostSource.SCHEDULE, resOct.source());
        assertTrue(resOct.unconfirmed());

        // Nov: entry overrides schedule (52,000, confirmed)
        EffectiveCost resNov = EffectiveCostResolver.resolve(nov, entries, schedules);
        assertEquals(Money.of(52_000), resNov.amount());
        assertEquals(CostSource.ENTRY, resNov.source());
        assertFalse(resNov.unconfirmed());

        // Dec: new schedule applies forward (55,000, unconfirmed), Oct stayed 50,000
        EffectiveCost resDec = EffectiveCostResolver.resolve(dec, entries, schedules);
        assertEquals(Money.of(55_000), resDec.amount());
        assertEquals(CostSource.SCHEDULE, resDec.source());
        assertTrue(resDec.unconfirmed());

        // Jan: schedule amount 0 ends the cost
        EffectiveCost resJan = EffectiveCostResolver.resolve(jan, entries, schedules);
        assertEquals(Money.ZERO, resJan.amount());
        assertEquals(CostSource.SCHEDULE, resJan.source());

        // Sep before any schedule: NONE
        EffectiveCost resSep =
                EffectiveCostResolver.resolve(CostMonth.parse("2026-09"), entries, schedules);
        assertEquals(Money.ZERO, resSep.amount());
        assertEquals(CostSource.NONE, resSep.source());
        assertFalse(resSep.unconfirmed());

        // Tie on same month/effectiveMonth resolves deterministically by highest seq
        EffectiveCost tieEntry =
                EffectiveCostResolver.resolve(
                        nov,
                        List.of(
                                new EntryVersion(nov, Money.of(100), 5),
                                new EntryVersion(nov, Money.of(200), 9)),
                        List.of());
        assertEquals(Money.of(200), tieEntry.amount());
    }

    @Test
    @DisplayName("CostEditPolicy enforces permissions, scope, old-month rule, and 50% note rule")
    void costEditPolicyRules() {
        UUID dmId = UUID.randomUUID();
        UUID utId = UUID.randomUUID();
        Clock clock = Clock.fixed(Instant.parse("2026-11-15T10:00:00Z"), ZoneOffset.UTC);

        CostCategory rent =
                new CostCategory(UUID.randomUUID(), "RENT", "Rent", CostKind.FIXED, true, true, 1);
        CostCategory elec =
                new CostCategory(
                        UUID.randomUUID(),
                        "ELECTRICITY",
                        "Electricity",
                        CostKind.VARIABLE,
                        true,
                        true,
                        4);
        CostCategory managerPay =
                new CostCategory(
                        UUID.randomUUID(),
                        "MANAGER_PAY",
                        "Manager Pay",
                        CostKind.FIXED,
                        true,
                        true,
                        2);

        AccessContext dmManager =
                new AccessContext(
                        UUID.randomUUID(),
                        "manager.dm",
                        AccountType.MANAGER,
                        new EffectivePermissions(
                                false,
                                Set.of(),
                                Map.of(Permission.COST_EDIT_VARIABLE, Set.of(dmId))),
                        Set.of(dmId),
                        false);

        AccessContext owner =
                new AccessContext(
                        UUID.randomUUID(),
                        "owner",
                        AccountType.OWNER,
                        EffectivePermissions.forOwner(),
                        Set.of(),
                        false);

        // Manager can edit variable cost at DM for current month
        CostEditPolicy.validateCostWrite(
                dmManager,
                elec,
                dmId,
                null,
                CostMonth.parse("2026-11"),
                Money.of(1000),
                Money.ZERO,
                null,
                clock);

        // Manager cannot edit variable cost at out-of-scope UT -> 404
        NotFoundException outOfScope =
                assertThrows(
                        NotFoundException.class,
                        () ->
                                CostEditPolicy.validateCostWrite(
                                        dmManager,
                                        elec,
                                        utId,
                                        null,
                                        CostMonth.parse("2026-11"),
                                        Money.of(1000),
                                        Money.ZERO,
                                        null,
                                        clock));
        assertEquals(ErrorCodes.NOT_FOUND, outOfScope.getErrorCode());

        // Manager cannot edit central cost or fixed category -> 403
        assertEquals(
                "FORBIDDEN",
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                dmManager,
                                                elec,
                                                null,
                                                null,
                                                CostMonth.parse("2026-11"),
                                                Money.of(1000),
                                                Money.ZERO,
                                                null,
                                                clock))
                        .getErrorCode());

        assertEquals(
                "FORBIDDEN",
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                dmManager,
                                                rent,
                                                dmId,
                                                null,
                                                CostMonth.parse("2026-11"),
                                                Money.of(1000),
                                                Money.ZERO,
                                                null,
                                                clock))
                        .getErrorCode());

        // Employee id disallowed on non-pay category
        assertThrows(
                FinanceRuleException.class,
                () ->
                        CostEditPolicy.validateCostWrite(
                                owner,
                                rent,
                                dmId,
                                UUID.randomUUID(),
                                CostMonth.parse("2026-11"),
                                Money.of(1000),
                                Money.ZERO,
                                "ok",
                                clock));

        // Employee id allowed on pay category for owner
        CostEditPolicy.validateCostWrite(
                owner,
                managerPay,
                dmId,
                UUID.randomUUID(),
                CostMonth.parse("2026-11"),
                Money.of(25000),
                Money.ZERO,
                null,
                clock);

        // Month older than previous Dhaka month (Nov -> prev is Oct -> Sep is older):
        // Manager gets 403; owner without note gets COST_NOTE_REQUIRED; owner with note succeeds
        assertEquals(
                "FORBIDDEN",
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                dmManager,
                                                elec,
                                                dmId,
                                                null,
                                                CostMonth.parse("2026-09"),
                                                Money.of(1000),
                                                Money.ZERO,
                                                "correction",
                                                clock))
                        .getErrorCode());
        assertEquals(
                ErrorCodes.COST_NOTE_REQUIRED,
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                owner,
                                                elec,
                                                dmId,
                                                null,
                                                CostMonth.parse("2026-09"),
                                                Money.of(1000),
                                                Money.ZERO,
                                                "  ",
                                                clock))
                        .getErrorCode());

        // Changing non-zero cost by <= 50% (100 -> 150 or 50) needs no note; > 50% (150.01 or
        // 49.99) requires note
        CostEditPolicy.validateCostWrite(
                dmManager,
                elec,
                dmId,
                null,
                CostMonth.parse("2026-11"),
                Money.of(150),
                Money.of(100),
                null,
                clock);
        assertEquals(
                ErrorCodes.COST_NOTE_REQUIRED,
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                dmManager,
                                                elec,
                                                dmId,
                                                null,
                                                CostMonth.parse("2026-11"),
                                                Money.parse("150.01"),
                                                Money.of(100),
                                                null,
                                                clock))
                        .getErrorCode());
        assertEquals(
                ErrorCodes.COST_NOTE_REQUIRED,
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostEditPolicy.validateCostWrite(
                                                dmManager,
                                                elec,
                                                dmId,
                                                null,
                                                CostMonth.parse("2026-11"),
                                                Money.parse("49.99"),
                                                Money.of(100),
                                                "",
                                                clock))
                        .getErrorCode());
    }

    @Test
    @DisplayName("CostProrator prorates partial 30 and 31 day months with HALF_UP per month")
    void costProrationAcrossMonths() {
        // 1000 * 10 / 31 = 322.5806 -> 322.58
        assertEquals(Money.parse("322.58"), CostProrator.prorateMonth(Money.of(1000), 10, 31));
        // 1000 * 10 / 30 = 333.3333 -> 333.33
        assertEquals(Money.parse("333.33"), CostProrator.prorateMonth(Money.of(1000), 10, 30));

        // Span across Nov 26 .. Dec 5: 5/30 of Nov (1000) + 5/31 of Dec (1200)
        // Nov: 5000/30 = 166.67; Dec: 6000/31 = 193.55 -> sum = 360.22
        PeriodRange range = new PeriodRange(LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 5));
        Money total =
                CostProrator.prorateRange(
                        range,
                        month ->
                                month.equals(CostMonth.parse("2026-11"))
                                        ? Money.of(1000)
                                        : Money.of(1200));
        assertEquals(Money.parse("360.22"), total);
    }

    @Test
    @DisplayName(
            "CostAllocator splits central costs exactly by EQUAL, BY_SALES, zero-sales fallback, and CUSTOM_PERCENT")
    void costAllocatorStrategiesAndValidation() {
        UUID locA = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID locB = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID locC = UUID.fromString("00000000-0000-0000-0000-000000000003");

        // Equal over 3 with remainder: 100.00 -> 33.34 + 33.33 + 33.33 = 100.00, deterministic
        // tie-break by id
        List<CostAllocator.AllocationTarget> equalTargets =
                List.of(
                        new CostAllocator.AllocationTarget(locC, Money.ZERO),
                        new CostAllocator.AllocationTarget(locA, Money.ZERO),
                        new CostAllocator.AllocationTarget(locB, Money.ZERO));
        Map<UUID, Money> equalSplit =
                CostAllocator.allocate(
                        Money.of(100), AllocationMethod.EQUAL, equalTargets, Map.of());
        assertEquals(Money.parse("33.34"), equalSplit.get(locA));
        assertEquals(Money.parse("33.33"), equalSplit.get(locB));
        assertEquals(Money.parse("33.33"), equalSplit.get(locC));

        // BY_SALES with positive sales
        List<CostAllocator.AllocationTarget> salesTargets =
                List.of(
                        new CostAllocator.AllocationTarget(locA, Money.of(100)),
                        new CostAllocator.AllocationTarget(locB, Money.of(300)));
        Map<UUID, Money> bySales =
                CostAllocator.allocate(
                        Money.of(40), AllocationMethod.BY_SALES, salesTargets, Map.of());
        assertEquals(Money.of(10), bySales.get(locA));
        assertEquals(Money.of(30), bySales.get(locB));

        // BY_SALES with 0 total sales falls back to EQUAL
        Map<UUID, Money> zeroSalesFallback =
                CostAllocator.allocate(
                        Money.of(100), AllocationMethod.BY_SALES, equalTargets, Map.of());
        assertEquals(Money.parse("33.34"), zeroSalesFallback.get(locA));

        // CUSTOM_PERCENT valid split summing to 100
        Map<UUID, BigDecimal> custom =
                Map.of(
                        locA, new BigDecimal("50.00"),
                        locB, new BigDecimal("30.00"),
                        locC, new BigDecimal("20.00"));
        Map<UUID, Money> customSplit =
                CostAllocator.allocate(
                        Money.of(1000), AllocationMethod.CUSTOM_PERCENT, equalTargets, custom);
        assertEquals(Money.of(500), customSplit.get(locA));
        assertEquals(Money.of(300), customSplit.get(locB));
        assertEquals(Money.of(200), customSplit.get(locC));

        // Validation rejects custom percent != 100
        assertEquals(
                ErrorCodes.ALLOCATION_INVALID,
                assertThrows(
                                FinanceRuleException.class,
                                () ->
                                        CostAllocator.validateRule(
                                                AllocationMethod.CUSTOM_PERCENT,
                                                List.of(
                                                        new CostAllocator.CustomShare(
                                                                locA, new BigDecimal("60")),
                                                        new CostAllocator.CustomShare(
                                                                locB, new BigDecimal("30"))),
                                                Set.of(locA, locB)))
                        .getErrorCode());
    }
}
