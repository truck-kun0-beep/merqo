package com.merqo.finance.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.money.Money;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.CostEditPolicy;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.persistence.CapitalEntryEntity;
import com.merqo.finance.persistence.CapitalEntryRepository;
import com.merqo.finance.persistence.CapitalEntryType;
import com.merqo.finance.service.CostSupport.UserSummary;
import com.merqo.user.AppUserRepository;

/** Service for owner-only business capital investment and withdrawal entries. */
@Service
public class CapitalService {

    private final CapitalEntryRepository capitalRepository;
    private final AppUserRepository userRepository;
    private final AuditService auditService;
    private final Clock clock;

    public CapitalService(
            CapitalEntryRepository capitalRepository,
            AppUserRepository userRepository,
            AuditService auditService,
            Clock clock) {
        this.capitalRepository = capitalRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Public representation of a capital entry. */
    public record CapitalEntryView(
            UUID id,
            CapitalEntryType entryType,
            BigDecimal amount,
            LocalDate entryDate,
            String note,
            UUID setBy,
            String setByUsername,
            String setByName,
            Instant setAt) {}

    /** Capital ledger overview with net totals and entries. */
    public record CapitalOverviewView(
            BigDecimal totalInvestment,
            BigDecimal totalWithdrawal,
            BigDecimal netCapital,
            List<CapitalEntryView> entries) {}

    /** Input to record a new capital entry. */
    public record RecordCapitalInput(CapitalEntryType entryType, BigDecimal amount, String note) {}

    @Transactional(readOnly = true)
    public CapitalOverviewView list(AccessContext context) {
        requireOwner(context);

        List<CapitalEntryEntity> rows = capitalRepository.findAllByOrderByEntryDateDescSetAtDesc();
        Set<UUID> actorIds = new LinkedHashSet<>();
        for (CapitalEntryEntity row : rows) {
            actorIds.add(row.getSetBy());
        }
        Map<UUID, UserSummary> users = CostSupport.loadUserSummaries(userRepository, actorIds);

        Money invested = Money.ZERO;
        Money withdrawn = Money.ZERO;
        List<CapitalEntryView> views = new java.util.ArrayList<>();
        for (CapitalEntryEntity row : rows) {
            Money amt = Money.of(row.getAmount());
            if (row.getEntryType() == CapitalEntryType.INVESTMENT) {
                invested = invested.plus(amt);
            } else {
                withdrawn = withdrawn.plus(amt);
            }
            UserSummary actor = users.get(row.getSetBy());
            views.add(toView(row, actor));
        }

        return new CapitalOverviewView(
                invested.amount(), withdrawn.amount(), invested.minus(withdrawn).amount(), views);
    }

    @Transactional
    public CapitalEntryView record(AccessContext context, RecordCapitalInput input) {
        requireOwner(context);

        if (input == null || input.entryType() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.CAPITAL_ENTRY_INVALID, "Entry type is required.");
        }
        String note = CostSupport.normalizeNote(input.note());
        if (note == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.CAPITAL_ENTRY_INVALID, "Note is required for capital entries.");
        }
        if (input.amount() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.CAPITAL_ENTRY_INVALID, "Amount is required.");
        }
        Money amount;
        try {
            amount = Money.of(input.amount());
        } catch (IllegalArgumentException ex) {
            throw FinanceRuleException.validation(
                    ErrorCodes.CAPITAL_ENTRY_INVALID, "Amount must have at most 2 decimal places.");
        }
        if (amount.amount().signum() <= 0
                || amount.amount().compareTo(CostEditPolicy.MAX_COST_AMOUNT) > 0) {
            throw FinanceRuleException.validation(
                    ErrorCodes.CAPITAL_ENTRY_INVALID,
                    "Capital amount must be greater than zero and at most 99,999,999.99.");
        }

        LocalDate entryDate = BusinessTime.today(clock);
        Instant now = BusinessTime.now(clock);
        CapitalEntryEntity saved =
                capitalRepository.save(
                        new CapitalEntryEntity(
                                UUID.randomUUID(),
                                input.entryType(),
                                amount.amount(),
                                entryDate,
                                note,
                                context.getUserId(),
                                now));

        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("entryType", saved.getEntryType().name());
        newValues.put("amount", saved.getAmount());
        newValues.put("entryDate", saved.getEntryDate().toString());
        newValues.put("note", saved.getNote());

        auditService.record(
                new AuditEvent(
                        AuditAction.CAPITAL_ENTRY_RECORDED,
                        "CAPITAL_ENTRY",
                        saved.getId(),
                        null,
                        context.getUserId(),
                        context.getUsername(),
                        Map.of(),
                        newValues,
                        null,
                        null));

        Map<UUID, UserSummary> users =
                CostSupport.loadUserSummaries(userRepository, Set.of(context.getUserId()));
        return toView(saved, users.get(context.getUserId()));
    }

    private static void requireOwner(AccessContext context) {
        if (!context.isOwner()) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "Only the business owner may view or record capital.");
        }
    }

    private static CapitalEntryView toView(CapitalEntryEntity entity, UserSummary actor) {
        return new CapitalEntryView(
                entity.getId(),
                entity.getEntryType(),
                Money.of(entity.getAmount()).amount(),
                entity.getEntryDate(),
                entity.getNote(),
                entity.getSetBy(),
                actor != null ? actor.username() : null,
                actor != null ? actor.fullName() : null,
                entity.getSetAt());
    }
}
