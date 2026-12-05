package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.money.Money;
import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.domain.EffectiveCostResolver;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.persistence.CostEntryVersionEntity;
import com.merqo.finance.persistence.CostScheduleVersionEntity;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/** Shared scoping, cost-version resolution, and display helpers for Phase 8 finance services. */
final class CostSupport {

    private CostSupport() {}

    /**
     * Composite key identifying a single cost slot (location/central, category, optional employee).
     */
    record CostSlotKey(UUID locationId, UUID categoryId, UUID employeeId) {}

    /** Display metadata for an actor or employee user. */
    record UserSummary(UUID id, String username, String fullName) {}

    static Location requireVisibleLocation(
            AccessContext context, LocationRepository locationRepository, UUID locationId) {
        Location location =
                locationRepository
                        .findById(locationId)
                        .orElseThrow(
                                () ->
                                        new NotFoundException(
                                                ErrorCodes.NOT_FOUND, "Location not found."));
        if (!context.isOwner() && !context.isInScope(locationId)) {
            throw new NotFoundException(ErrorCodes.NOT_FOUND, "Location not found.");
        }
        return location;
    }

    static void requireCostReadAtLocation(
            AccessContext context,
            FinanceVisibility visibility,
            LocationRepository locationRepository,
            UUID locationId) {
        requireVisibleLocation(context, locationRepository, locationId);
        if (!visibility.canSeeCosts(locationId)) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view costs here.");
        }
    }

    static void requireCompanyVisibility(FinanceVisibility visibility) {
        if (!visibility.canSeeCompany()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN,
                    "Viewing central or company-wide finance data requires company access.");
        }
    }

    static Money parseMoney(BigDecimal raw, String fieldLabel) {
        if (raw == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, fieldLabel + " is required.");
        }
        try {
            return Money.of(raw);
        } catch (IllegalArgumentException ex) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED,
                    fieldLabel + " must have at most 2 decimal places.");
        }
    }

    static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String trimmed = note.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static EffectiveCostResolver.EffectiveCost resolveSlot(
            CostMonth targetMonth,
            List<CostEntryVersionEntity> entries,
            List<CostScheduleVersionEntity> schedules) {
        List<EffectiveCostResolver.EntryVersion> entryVersions =
                entries == null
                        ? List.of()
                        : entries.stream()
                                .map(
                                        e ->
                                                new EffectiveCostResolver.EntryVersion(
                                                        CostMonth.of(e.getMonth()),
                                                        Money.of(e.getAmount()),
                                                        e.getSeq()))
                                .toList();
        List<EffectiveCostResolver.ScheduleVersion> scheduleVersions =
                schedules == null
                        ? List.of()
                        : schedules.stream()
                                .map(
                                        s ->
                                                new EffectiveCostResolver.ScheduleVersion(
                                                        CostMonth.of(s.getEffectiveMonth()),
                                                        Money.of(s.getAmount()),
                                                        s.getSeq()))
                                .toList();
        return EffectiveCostResolver.resolve(targetMonth, entryVersions, scheduleVersions);
    }

    static EffectiveCostResolver.EffectiveCost resolveScheduleOnly(
            CostMonth targetMonth, List<CostScheduleVersionEntity> schedules) {
        return resolveSlot(targetMonth, List.of(), schedules);
    }

    static CostEntryVersionEntity latestEntryForMonth(
            List<CostEntryVersionEntity> entries, CostMonth month) {
        if (entries == null || entries.isEmpty()) {
            return null;
        }
        return entries.stream()
                .filter(e -> CostMonth.of(e.getMonth()).equals(month))
                .max(Comparator.comparingLong(CostEntryVersionEntity::getSeq))
                .orElse(null);
    }

    static CostScheduleVersionEntity latestScheduleUpToMonth(
            List<CostScheduleVersionEntity> schedules, CostMonth month) {
        if (schedules == null || schedules.isEmpty()) {
            return null;
        }
        return schedules.stream()
                .filter(s -> !CostMonth.of(s.getEffectiveMonth()).isAfter(month))
                .max(
                        Comparator.comparing(CostScheduleVersionEntity::getEffectiveMonth)
                                .thenComparingLong(CostScheduleVersionEntity::getSeq))
                .orElse(null);
    }

    static List<CostEntryVersionEntity> filterEntriesSlot(
            List<CostEntryVersionEntity> entries,
            UUID locationId,
            UUID categoryId,
            UUID employeeId) {
        List<CostEntryVersionEntity> result = new ArrayList<>();
        for (CostEntryVersionEntity e : entries) {
            if (java.util.Objects.equals(e.getLocationId(), locationId)
                    && java.util.Objects.equals(e.getCategoryId(), categoryId)
                    && java.util.Objects.equals(e.getEmployeeId(), employeeId)) {
                result.add(e);
            }
        }
        return result;
    }

    static List<CostScheduleVersionEntity> filterSchedulesSlot(
            List<CostScheduleVersionEntity> schedules,
            UUID locationId,
            UUID categoryId,
            UUID employeeId) {
        List<CostScheduleVersionEntity> result = new ArrayList<>();
        for (CostScheduleVersionEntity s : schedules) {
            if (java.util.Objects.equals(s.getLocationId(), locationId)
                    && java.util.Objects.equals(s.getCategoryId(), categoryId)
                    && java.util.Objects.equals(s.getEmployeeId(), employeeId)) {
                result.add(s);
            }
        }
        return result;
    }

    static boolean canEditSlot(
            AccessContext context, CostCategory category, UUID locationId, UUID employeeId) {
        if (context.isOwner()) {
            return true;
        }
        if (locationId != null && !context.isInScope(locationId)) {
            return false;
        }
        boolean requiresFixed =
                locationId == null
                        || category.kind() == CostKind.FIXED
                        || employeeId != null
                        || category.isEmployeePay();
        if (requiresFixed) {
            return context.can(Permission.COST_EDIT_FIXED);
        }
        return context.can(Permission.COST_EDIT_VARIABLE, locationId);
    }

    static Map<UUID, UserSummary> loadUserSummaries(
            AppUserRepository userRepository, Set<UUID> userIds) {
        Map<UUID, UserSummary> result = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return result;
        }
        for (AppUser user : userRepository.findAllById(userIds)) {
            result.put(
                    user.getId(),
                    new UserSummary(user.getId(), user.getUsername(), user.getFullName()));
        }
        return result;
    }

    record WinnerMeta(UUID setBy, Instant setAt, String note) {}

    static WinnerMeta winnerMeta(
            CostMonth targetMonth,
            EffectiveCostResolver.EffectiveCost resolved,
            List<CostEntryVersionEntity> entries,
            List<CostScheduleVersionEntity> schedules) {
        if (resolved.source() == EffectiveCostResolver.CostSource.ENTRY) {
            CostEntryVersionEntity winner = latestEntryForMonth(entries, targetMonth);
            if (winner != null) {
                return new WinnerMeta(winner.getSetBy(), winner.getSetAt(), winner.getNote());
            }
        } else if (resolved.source() == EffectiveCostResolver.CostSource.SCHEDULE) {
            CostScheduleVersionEntity winner = latestScheduleUpToMonth(schedules, targetMonth);
            if (winner != null) {
                return new WinnerMeta(winner.getSetBy(), winner.getSetAt(), winner.getNote());
            }
        }
        return new WinnerMeta(null, null, null);
    }
}
