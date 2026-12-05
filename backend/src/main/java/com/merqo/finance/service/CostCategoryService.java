package com.merqo.finance.service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.Permission;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.error.ForbiddenException;
import com.merqo.common.error.NotFoundException;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.CostCategory;
import com.merqo.finance.domain.CostEditPolicy;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.domain.FinanceRuleException;
import com.merqo.finance.domain.FinanceVisibility;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.location.LocationRepository;

/** Service for reading and managing operating cost categories. */
@Service
public class CostCategoryService {

    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9_]{2,40}$");

    private final CostCategoryRepository categoryRepository;
    private final LocationRepository locationRepository;
    private final AuditService auditService;
    private final Clock clock;

    public CostCategoryService(
            CostCategoryRepository categoryRepository,
            LocationRepository locationRepository,
            AuditService auditService,
            Clock clock) {
        this.categoryRepository = categoryRepository;
        this.locationRepository = locationRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    /** Public summary of a cost category. */
    public record CostCategoryView(
            UUID id,
            String code,
            String label,
            CostKind kind,
            boolean active,
            boolean system,
            boolean employeePay,
            int sortOrder) {
        public static CostCategoryView from(CostCategory domain) {
            return new CostCategoryView(
                    domain.id(),
                    domain.code(),
                    domain.label(),
                    domain.kind(),
                    domain.active(),
                    domain.system(),
                    domain.isEmployeePay(),
                    domain.sortOrder());
        }
    }

    /** Input to create a custom cost category. */
    public record CreateCategoryInput(
            String code, String label, CostKind kind, Integer sortOrder) {}

    /** Input to update a cost category. */
    public record UpdateCategoryInput(
            String label, CostKind kind, Boolean active, Integer sortOrder) {}

    @Transactional(readOnly = true)
    public List<CostCategoryView> list(AccessContext context, Boolean activeOnly) {
        FinanceVisibility visibility = FinanceVisibility.of(context);
        Set<UUID> allLocationIds = Set.copyOf(locationRepository.findAllIds());
        boolean hasAnyCostRead =
                visibility.canSeeCompany()
                        || !visibility.costLocations(allLocationIds).isEmpty()
                        || context.can(Permission.COST_EDIT_FIXED);
        if (!hasAnyCostRead) {
            throw new ForbiddenException(
                    ErrorCodes.FORBIDDEN, "You do not have permission to view cost categories.");
        }

        List<CostCategoryEntity> entities =
                Boolean.TRUE.equals(activeOnly)
                        ? categoryRepository.findByIsActiveTrueOrderBySortOrderAscLabelAsc()
                        : categoryRepository.findAllByOrderBySortOrderAscLabelAsc();

        return entities.stream()
                .map(CostCategoryEntity::toDomain)
                .filter(c -> visibility.canSeeEmployeePay() || !c.isEmployeePay())
                .map(CostCategoryView::from)
                .toList();
    }

    @Transactional
    public CostCategoryView create(AccessContext context, CreateCategoryInput input) {
        CostEditPolicy.requireFixedEdit(context);

        if (input == null || input.code() == null || input.code().isBlank()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category code is required.");
        }
        String normalizedCode = input.code().trim().toUpperCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(normalizedCode).matches()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED,
                    "Category code must be 2 to 40 uppercase letters, digits, or underscores.");
        }
        if (input.label() == null || input.label().isBlank()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category label is required.");
        }
        String trimmedLabel = input.label().trim();
        if (trimmedLabel.length() > 80) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category label must be at most 80 characters.");
        }
        if (input.kind() == null) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category kind is required.");
        }
        if (categoryRepository.existsByCodeIgnoreCase(normalizedCode)) {
            throw new ConflictException(
                    ErrorCodes.CONFLICT, "Cost category code already exists: " + normalizedCode);
        }

        int sortOrder = input.sortOrder() != null ? input.sortOrder() : 100;
        Instant now = BusinessTime.now(clock);
        CostCategoryEntity entity =
                new CostCategoryEntity(
                        UUID.randomUUID(),
                        normalizedCode,
                        trimmedLabel,
                        input.kind(),
                        true,
                        false,
                        sortOrder,
                        now,
                        now);
        CostCategoryEntity saved = categoryRepository.save(entity);

        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("code", saved.getCode());
        newValues.put("label", saved.getLabel());
        newValues.put("kind", saved.getKind().name());
        newValues.put("active", saved.isActive());
        newValues.put("sortOrder", saved.getSortOrder());

        auditService.record(
                new AuditEvent(
                        AuditAction.COST_CATEGORY_CREATED,
                        "COST_CATEGORY",
                        saved.getId(),
                        null,
                        context.getUserId(),
                        context.getUsername(),
                        Map.of(),
                        newValues,
                        null,
                        null));

        return CostCategoryView.from(saved.toDomain());
    }

    @Transactional
    public CostCategoryView update(
            AccessContext context, UUID categoryId, UpdateCategoryInput input) {
        CostEditPolicy.requireFixedEdit(context);

        CostCategoryEntity entity =
                categoryRepository
                        .findById(categoryId)
                        .orElseThrow(
                                () ->
                                        new NotFoundException(
                                                ErrorCodes.NOT_FOUND, "Cost category not found."));

        if (input == null || input.label() == null || input.label().isBlank()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category label is required.");
        }
        String trimmedLabel = input.label().trim();
        if (trimmedLabel.length() > 80) {
            throw FinanceRuleException.validation(
                    ErrorCodes.VALIDATION_FAILED, "Category label must be at most 80 characters.");
        }

        CostKind nextKind = input.kind() != null ? input.kind() : entity.getKind();
        boolean nextActive = input.active() != null ? input.active() : entity.isActive();
        int nextSortOrder = input.sortOrder() != null ? input.sortOrder() : entity.getSortOrder();

        if (entity.isSystem() && nextKind != entity.getKind()) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN,
                    "Cannot change kind of built-in system category.");
        }
        if (entity.isSystem() && !nextActive) {
            throw FinanceRuleException.validation(
                    ErrorCodes.COST_CATEGORY_UNKNOWN,
                    "Cannot deactivate built-in system category.");
        }

        Map<String, Object> oldValues = new LinkedHashMap<>();
        oldValues.put("label", entity.getLabel());
        oldValues.put("kind", entity.getKind().name());
        oldValues.put("active", entity.isActive());
        oldValues.put("sortOrder", entity.getSortOrder());

        entity.setLabel(trimmedLabel);
        entity.setKind(nextKind);
        entity.setActive(nextActive);
        entity.setSortOrder(nextSortOrder);
        entity.setUpdatedAt(BusinessTime.now(clock));

        CostCategoryEntity saved = categoryRepository.save(entity);

        Map<String, Object> newValues = new LinkedHashMap<>();
        newValues.put("label", saved.getLabel());
        newValues.put("kind", saved.getKind().name());
        newValues.put("active", saved.isActive());
        newValues.put("sortOrder", saved.getSortOrder());

        auditService.record(
                new AuditEvent(
                        AuditAction.COST_CATEGORY_UPDATED,
                        "COST_CATEGORY",
                        saved.getId(),
                        null,
                        context.getUserId(),
                        context.getUsername(),
                        oldValues,
                        newValues,
                        null,
                        null));

        return CostCategoryView.from(saved.toDomain());
    }
}
