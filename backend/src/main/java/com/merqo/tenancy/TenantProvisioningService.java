package com.merqo.tenancy;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.access.AccountType;
import com.merqo.access.Permission;
import com.merqo.access.PermissionTemplate;
import com.merqo.access.PermissionTemplateRepository;
import com.merqo.access.TemplatePermission;
import com.merqo.access.TemplatePermissionRepository;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditEvent;
import com.merqo.audit.AuditService;
import com.merqo.common.error.ConflictException;
import com.merqo.common.error.ValidationException;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;
import com.merqo.user.PasswordPolicy;
import com.merqo.user.Username;

/**
 * Provisions a new isolated tenant ({@link Business}) together with its default settings, seeded
 * permission templates, system cost categories, and owner account in a single database transaction.
 */
@Service
public class TenantProvisioningService {

    public static final UUID DEFAULT_BUSINESS_ID =
            UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final BusinessRepository businessRepository;
    private final PermissionTemplateRepository templateRepository;
    private final TemplatePermissionRepository templatePermissionRepository;
    private final CostCategoryRepository costCategoryRepository;
    private final SettingService settingService;
    private final AppUserRepository userRepository;
    private final LoginDirectoryService loginDirectoryService;
    private final AuditService auditService;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public TenantProvisioningService(
            BusinessRepository businessRepository,
            PermissionTemplateRepository templateRepository,
            TemplatePermissionRepository templatePermissionRepository,
            CostCategoryRepository costCategoryRepository,
            SettingService settingService,
            AppUserRepository userRepository,
            LoginDirectoryService loginDirectoryService,
            AuditService auditService,
            PasswordPolicy passwordPolicy,
            PasswordEncoder passwordEncoder,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.businessRepository = businessRepository;
        this.templateRepository = templateRepository;
        this.templatePermissionRepository = templatePermissionRepository;
        this.costCategoryRepository = costCategoryRepository;
        this.settingService = settingService;
        this.userRepository = userRepository;
        this.loginDirectoryService = loginDirectoryService;
        this.auditService = auditService;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * Provisioning outcome containing the newly created business and its owner user.
     *
     * @param business persisted tenant record
     * @param owner persisted owner account
     */
    public record ProvisionedBusiness(Business business, AppUser owner) {}

    /**
     * Creates a new {@link Business}, default settings, permission templates, cost categories, and
     * owner user atomically in one transaction.
     */
    public ProvisionedBusiness createBusinessWithOwner(
            String businessName, String ownerUsername, String ownerEmail, String ownerPassword) {
        return createBusinessWithOwner(
                businessName,
                deriveUniqueSlug(businessName),
                ownerUsername,
                ownerEmail,
                ownerPassword,
                "TRIAL",
                false,
                false);
    }

    /**
     * Creates a new {@link Business}, default settings, permission templates, cost categories, and
     * owner user atomically in one transaction.
     */
    public ProvisionedBusiness createBusinessWithOwner(
            String businessName,
            String slug,
            String ownerUsername,
            String ownerEmail,
            String ownerPassword,
            String planCode,
            boolean demo,
            boolean mustChangePassword) {
        String cleanName = requireBusinessName(businessName);
        String cleanSlug = normalizeAndValidateSlug(slug);
        Username normalizedUsername = Username.of(ownerUsername);
        String normalizedEmail = LoginDirectoryService.normalize(ownerEmail);

        PasswordPolicy.Result passwordCheck =
                passwordPolicy.validateForOwner(ownerPassword, normalizedUsername.value());
        if (!passwordCheck.valid()) {
            throw new ValidationException("PASSWORD_POLICY", passwordCheck.message());
        }

        UUID businessId = UUID.randomUUID();
        return TenantContext.callWith(
                businessId,
                () ->
                        transactionTemplate.execute(
                                status -> {
                                    if (businessRepository
                                            .findBySlugIgnoreCase(cleanSlug)
                                            .isPresent()) {
                                        throw new ConflictException(
                                                "DUPLICATE_VALUE",
                                                "This business slug is already taken.");
                                    }
                                    loginDirectoryService.assertAvailable(
                                            normalizedUsername.value(), normalizedEmail);

                                    Instant now = Instant.now(clock);
                                    Business business =
                                            new Business(
                                                    businessId,
                                                    cleanName,
                                                    cleanSlug,
                                                    planCode == null || planCode.isBlank()
                                                            ? "TRIAL"
                                                            : planCode.trim(),
                                                    demo,
                                                    now);
                                    businessRepository.saveAndFlush(business);
                                    AppUser owner =
                                            seedTenantState(
                                                    business,
                                                    normalizedUsername.value(),
                                                    normalizedEmail,
                                                    ownerPassword,
                                                    mustChangePassword,
                                                    now);
                                    return new ProvisionedBusiness(business, owner);
                                }));
    }

    private AppUser seedTenantState(
            Business business,
            String username,
            String email,
            String rawPassword,
            boolean mustChangePassword,
            Instant now) {
        // 1. Default business settings
        Map<String, String> defaultSettings = new LinkedHashMap<>();
        java.util.Set<String> readOnly = SettingKey.readOnlyKeys();
        for (SettingKey key : SettingKey.all()) {
            if (!readOnly.contains(key.getKey())) {
                defaultSettings.put(key.getKey(), key.getDefaultValue());
            }
        }
        defaultSettings.put(SettingKey.BUSINESS_NAME.getKey(), business.getName());
        if (email != null) {
            defaultSettings.put(SettingKey.BUSINESS_EMAIL.getKey(), email);
        }
        settingService.writeAll(defaultSettings);

        // 2. Seed system permission templates (matches V3 + V15)
        for (TenantSeedCatalog.TemplateSeed seed : TenantSeedCatalog.TEMPLATES) {
            PermissionTemplate template =
                    new PermissionTemplate(
                            UUID.randomUUID(),
                            seed.code(),
                            seed.name(),
                            seed.description(),
                            true,
                            now);
            templateRepository.save(template);
            for (Permission permission : seed.permissions()) {
                templatePermissionRepository.save(
                        new TemplatePermission(template.getId(), permission.name(), now));
            }
        }

        // 3. Seed system cost categories (matches V17)
        for (TenantSeedCatalog.CostCategorySeed seed : TenantSeedCatalog.COST_CATEGORIES) {
            costCategoryRepository.save(
                    new CostCategoryEntity(
                            UUID.randomUUID(),
                            seed.code(),
                            seed.label(),
                            seed.kind(),
                            true,
                            true,
                            seed.sortOrder(),
                            now,
                            now));
        }

        // 4. Create the business owner & maintain login_directory
        AppUser owner =
                new AppUser(
                        UUID.randomUUID(),
                        username,
                        email,
                        "Owner",
                        passwordEncoder.encode(rawPassword),
                        AccountType.OWNER,
                        now);
        owner.setMustChangePassword(mustChangePassword);
        owner = userRepository.saveAndFlush(owner);
        loginDirectoryService.register(owner, business.getId(), now);

        auditService.record(
                new AuditEvent.Builder(AuditAction.OWNER_BOOTSTRAPPED, "app_users")
                        .entityId(owner.getId())
                        .actor(owner.getId(), owner.getUsername())
                        .added("username", owner.getUsername())
                        .added("businessSlug", business.getSlug())
                        .build());
        return owner;
    }

    /** Generates a unique URL-safe business slug (3..40 lowercase alphanumerics/hyphens). */
    public String deriveUniqueSlug(String businessName) {
        String base = slugBase(businessName);
        if (businessRepository.findBySlugIgnoreCase(base).isEmpty()) {
            return base;
        }
        for (int attempt = 0; attempt < 20; attempt++) {
            String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
            int maxPrefix = Math.max(3, 40 - 1 - suffix.length());
            String prefix = base.length() > maxPrefix ? base.substring(0, maxPrefix) : base;
            String candidate = prefix.replaceAll("-+$", "") + "-" + suffix;
            if (candidate.length() >= 3
                    && businessRepository.findBySlugIgnoreCase(candidate).isEmpty()) {
                return candidate;
            }
        }
        throw new IllegalStateException(
                "Could not allocate a unique slug for business: " + businessName);
    }

    public static String slugBase(String businessName) {
        String cleaned =
                (businessName == null ? "business" : businessName)
                        .toLowerCase(Locale.ROOT)
                        .replaceAll("[^a-z0-9]+", "-")
                        .replaceAll("^-+|-+$", "");
        if (cleaned.length() < 3) {
            cleaned = (cleaned + "-biz").replaceAll("^-+", "");
        }
        if (cleaned.length() > 40) {
            cleaned = cleaned.substring(0, 40).replaceAll("-+$", "");
        }
        return cleaned.length() < 3 ? "business" : cleaned;
    }

    private static String requireBusinessName(String rawName) {
        String trimmed = rawName == null ? "" : rawName.trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) {
            throw new ValidationException(
                    "VALIDATION_FAILED", "Business name must be between 1 and 120 characters.");
        }
        return trimmed;
    }

    private static String normalizeAndValidateSlug(String rawSlug) {
        String normalized = rawSlug == null ? "" : rawSlug.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("^[a-z0-9-]{3,40}$")) {
            throw new ValidationException(
                    "VALIDATION_FAILED",
                    "Business slug must be 3 to 40 lowercase letters, digits or hyphens.");
        }
        return normalized;
    }
}
