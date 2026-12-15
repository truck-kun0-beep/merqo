package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.merqo.access.PermissionTemplate;
import com.merqo.access.PermissionTemplateRepository;
import com.merqo.catalog.Brand;
import com.merqo.catalog.BrandRepository;
import com.merqo.common.error.ConflictException;
import com.merqo.finance.domain.CostKind;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.payments.domain.PaymentReferenceGuard;
import com.merqo.pos.CashSession;
import com.merqo.pos.CashSessionRepository;
import com.merqo.pos.Sale;
import com.merqo.pos.SalePayment;
import com.merqo.pos.SalePaymentRepository;
import com.merqo.pos.SaleRepository;
import com.merqo.pos.domain.PaymentMethod;
import com.merqo.settings.SettingKey;
import com.merqo.settings.SettingService;
import com.merqo.tenancy.TenantProvisioningService.ProvisionedBusiness;

@SpringBootTest(properties = "merqo.demo-mode=false")
@ActiveProfiles("test")
@WithoutDefaultTenant
class TenantProvisioningAndScopingIntegrationTest {

    @Autowired private TenantProvisioningService provisioningService;
    @Autowired private BusinessRepository businessRepository;
    @Autowired private PermissionTemplateRepository templateRepository;
    @Autowired private CostCategoryRepository costCategoryRepository;
    @Autowired private SettingService settingService;
    @Autowired private LoginDirectoryRepository loginDirectoryRepository;
    @Autowired private NumberService numberService;
    @Autowired private BrandRepository brandRepository;
    @Autowired private PaymentReferenceGuard paymentReferenceGuard;
    @Autowired private LocationRepository locationRepository;
    @Autowired private CashSessionRepository cashSessionRepository;
    @Autowired private SaleRepository saleRepository;
    @Autowired private SalePaymentRepository salePaymentRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private TransactionTemplate transactionTemplate;

    @AfterEach
    void cleanupContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("TenantOwned rejects save without active TenantContext before DB roundtrip")
    void tenantOwnedRequiresActiveContextOnPersist() {
        TenantContext.clear();
        Brand brand = new Brand(UUID.randomUUID(), "Orphan-" + UUID.randomUUID(), Instant.now());
        org.springframework.dao.InvalidDataAccessApiUsageException ex =
                assertThrows(
                        org.springframework.dao.InvalidDataAccessApiUsageException.class,
                        () -> brandRepository.saveAndFlush(brand));
        assertTrue(ex.getCause() instanceof IllegalStateException);
    }

    @Test
    @DisplayName(
            "provisioned business receives exact same permission templates and cost categories as default business and rolls back on collision")
    void provisioningSeedsExactTemplatesCostCategoriesSettingsAndOwnerAtomically() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String ownerUser = "provowner_" + suffix;
        String ownerEmail = ownerUser + "@example.com";

        ProvisionedBusiness provisioned =
                provisioningService.createBusinessWithOwner(
                        "Provisioned Mart " + suffix,
                        "prov-mart-" + suffix,
                        ownerUser,
                        ownerEmail,
                        "StrongPass#2026!",
                        "TRIAL",
                        false,
                        false);

        UUID newBizId = provisioned.business().getId();
        assertEquals("prov-mart-" + suffix, provisioned.business().getSlug());
        assertEquals(newBizId, provisioned.owner().getBusinessId());

        // Directory entries created in same transaction
        LoginDirectoryEntry userEntry = loginDirectoryRepository.findById(ownerUser).orElseThrow();
        LoginDirectoryEntry emailEntry =
                loginDirectoryRepository.findById(ownerEmail).orElseThrow();
        assertEquals(newBizId, userEntry.getBusinessId());
        assertEquals(newBizId, emailEntry.getBusinessId());

        // Compare seeded templates (code -> name, description, system, active, permission set)
        Map<String, TemplateSnapshot> defaultTemplates =
                loadTemplates(TenantProvisioningService.DEFAULT_BUSINESS_ID);
        Map<String, TemplateSnapshot> newTemplates = loadTemplates(newBizId);
        assertEquals(7, defaultTemplates.size());
        assertEquals(defaultTemplates, newTemplates);

        // Compare seeded cost categories (code -> label, kind, system, active, sortOrder)
        Map<String, CostCategorySnapshot> defaultCats =
                loadCostCategories(TenantProvisioningService.DEFAULT_BUSINESS_ID);
        Map<String, CostCategorySnapshot> newCats = loadCostCategories(newBizId);
        assertEquals(10, defaultCats.size());
        assertEquals(defaultCats, newCats);

        // Compare business name & email settings
        String bizNameSetting =
                TenantContext.callWith(
                        newBizId, () -> settingService.getString(SettingKey.BUSINESS_NAME));
        assertEquals("Provisioned Mart " + suffix, bizNameSetting);

        // Global username collision across businesses fails cleanly & rolls back new Business
        String failingSlug = "rollback-" + suffix;
        assertThrows(
                ConflictException.class,
                () ->
                        provisioningService.createBusinessWithOwner(
                                "Rollback Shop",
                                failingSlug,
                                ownerUser,
                                "other-" + suffix + "@example.com",
                                "StrongPass#2026!",
                                "TRIAL",
                                false,
                                false));
        assertFalse(businessRepository.findBySlugIgnoreCase(failingSlug).isPresent());
    }

    @Test
    @DisplayName(
            "NumberService allocates independent sequential counters per business starting at 1")
    void numberServiceIsPerBusinessAndRequiresTenant() {
        TenantContext.clear();
        assertThrows(
                IllegalStateException.class, () -> numberService.next(NumberService.ORDER_NUMBER));

        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness bizA =
                provisioningService.createBusinessWithOwner(
                        "Counter A " + suffix,
                        "cnta-" + suffix,
                        "cnta_" + suffix,
                        null,
                        "StrongPass#2026!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness bizB =
                provisioningService.createBusinessWithOwner(
                        "Counter B " + suffix,
                        "cntb-" + suffix,
                        "cntb_" + suffix,
                        null,
                        "StrongPass#2026!",
                        "TRIAL",
                        false,
                        false);

        long a1 =
                TenantContext.callWith(
                        bizA.business().getId(),
                        () -> numberService.next(NumberService.ORDER_NUMBER));
        long a2 =
                TenantContext.callWith(
                        bizA.business().getId(),
                        () -> numberService.next(NumberService.ORDER_NUMBER));
        long b1 =
                TenantContext.callWith(
                        bizB.business().getId(),
                        () -> numberService.next(NumberService.ORDER_NUMBER));

        assertEquals(1L, a1);
        assertEquals(2L, a2);
        assertEquals(1L, b1);
    }

    @Test
    @DisplayName(
            "PaymentReferenceGuard isolates bKash/Nagad TrxID checks and advisory locks per tenant")
    void paymentReferenceGuardAllowsSameTrxIdAcrossBusinessesButBlocksWithinSameBusiness() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness bizA =
                provisioningService.createBusinessWithOwner(
                        "Pay A " + suffix,
                        "paya-" + suffix,
                        "paya_" + suffix,
                        null,
                        "StrongPass#2026!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness bizB =
                provisioningService.createBusinessWithOwner(
                        "Pay B " + suffix,
                        "payb-" + suffix,
                        "payb_" + suffix,
                        null,
                        "StrongPass#2026!",
                        "TRIAL",
                        false,
                        false);

        String sharedTrx = "TRX" + suffix.toUpperCase();
        Instant now = Instant.now();

        // Record a bKash POS sale payment in Business A
        TenantContext.runWith(
                bizA.business().getId(),
                () ->
                        transactionTemplate.executeWithoutResult(
                                status -> {
                                    Location loc =
                                            locationRepository.save(
                                                    new Location(
                                                            UUID.randomUUID(),
                                                            "BR1",
                                                            "Branch 1",
                                                            com.merqo.access.LocationType.BRANCH,
                                                            now));
                                    CashSession session =
                                            cashSessionRepository.save(
                                                    new CashSession(
                                                            UUID.randomUUID(),
                                                            "CS-000001",
                                                            loc.getId(),
                                                            bizA.owner().getId(),
                                                            BigDecimal.ZERO,
                                                            now));
                                    Sale sale =
                                            saleRepository.save(
                                                    new Sale(
                                                            UUID.randomUUID(),
                                                            "MQ-2026-000001",
                                                            loc.getId(),
                                                            session.getId(),
                                                            bizA.owner().getId(),
                                                            new BigDecimal("100.00"),
                                                            BigDecimal.ZERO,
                                                            BigDecimal.ZERO,
                                                            null,
                                                            null,
                                                            BigDecimal.ZERO,
                                                            new BigDecimal("100.00"),
                                                            PaymentMethod.BKASH,
                                                            null,
                                                            null,
                                                            "idem-1",
                                                            "hash-1",
                                                            null,
                                                            null,
                                                            now));
                                    salePaymentRepository.saveAndFlush(
                                            new SalePayment(
                                                    UUID.randomUUID(),
                                                    sale.getId(),
                                                    PaymentMethod.BKASH,
                                                    new BigDecimal("100.00"),
                                                    new BigDecimal("100.00"),
                                                    BigDecimal.ZERO,
                                                    sharedTrx,
                                                    now));
                                }));

        // Duplicate inside Business A throws DUPLICATE_REFERENCE
        TenantContext.runWith(
                bizA.business().getId(),
                () ->
                        transactionTemplate.executeWithoutResult(
                                status ->
                                        assertThrows(
                                                ConflictException.class,
                                                () ->
                                                        paymentReferenceGuard.requireUniqueTrxId(
                                                                "BKASH", sharedTrx))));

        // Same TrxID inside Business B passes cleanly!
        boolean bAllowed =
                TenantContext.callWith(
                        bizB.business().getId(),
                        () ->
                                Boolean.TRUE.equals(
                                        transactionTemplate.execute(
                                                status -> {
                                                    paymentReferenceGuard.requireUniqueTrxId(
                                                            "BKASH", sharedTrx);
                                                    return true;
                                                })));
        assertTrue(bAllowed);
    }

    private Map<String, TemplateSnapshot> loadTemplates(UUID businessId) {
        return TenantContext.callWith(
                businessId,
                () ->
                        transactionTemplate.execute(
                                status -> {
                                    entityManager.clear();
                                    List<PermissionTemplate> templates =
                                            templateRepository.findAllByOrderByCodeAsc();
                                    Map<String, TemplateSnapshot> map = new LinkedHashMap<>();
                                    for (PermissionTemplate pt : templates) {
                                        Set<String> perms =
                                                new LinkedHashSet<>(
                                                        templateRepository.findPermissionCodes(
                                                                pt.getId()));
                                        map.put(
                                                pt.getCode(),
                                                new TemplateSnapshot(
                                                        pt.getName(),
                                                        pt.getDescription(),
                                                        pt.isSystem(),
                                                        pt.isActive(),
                                                        perms));
                                    }
                                    return map;
                                }));
    }

    private Map<String, CostCategorySnapshot> loadCostCategories(UUID businessId) {
        return TenantContext.callWith(
                businessId,
                () ->
                        transactionTemplate.execute(
                                status -> {
                                    entityManager.clear();
                                    Map<String, CostCategorySnapshot> map = new LinkedHashMap<>();
                                    for (CostCategoryEntity c :
                                            costCategoryRepository
                                                    .findAllByOrderBySortOrderAscLabelAsc()) {
                                        if (!c.isSystem()) {
                                            continue;
                                        }
                                        map.put(
                                                c.getCode(),
                                                new CostCategorySnapshot(
                                                        c.getLabel(),
                                                        c.getKind(),
                                                        c.isSystem(),
                                                        c.isActive(),
                                                        c.getSortOrder()));
                                    }
                                    return map;
                                }));
    }

    private record TemplateSnapshot(
            String name,
            String description,
            boolean system,
            boolean active,
            Set<String> permissions) {}

    private record CostCategorySnapshot(
            String label, CostKind kind, boolean system, boolean active, int sortOrder) {}
}
