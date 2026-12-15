package com.merqo.demo;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import tools.jackson.databind.ObjectMapper;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.merqo.access.AccessContext;
import com.merqo.access.PermissionService;
import com.merqo.catalog.Brand;
import com.merqo.catalog.BrandRepository;
import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcode;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.catalog.VariantPriceHistory;
import com.merqo.catalog.VariantPriceHistoryRepository;
import com.merqo.catalog.domain.DiscountType;
import com.merqo.common.time.BusinessTime;
import com.merqo.finance.domain.AllocationMethod;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.persistence.AllocationRuleVersionRepository;
import com.merqo.finance.persistence.CapitalEntryRepository;
import com.merqo.finance.persistence.CapitalEntryType;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.persistence.CostScheduleVersionRepository;
import com.merqo.finance.service.AllocationService;
import com.merqo.finance.service.AllocationService.SaveRuleInput;
import com.merqo.finance.service.AllocationService.SaveShareInput;
import com.merqo.finance.service.CapitalService;
import com.merqo.finance.service.CapitalService.RecordCapitalInput;
import com.merqo.finance.service.CostService;
import com.merqo.finance.service.CostService.SetEntryInput;
import com.merqo.finance.service.CostService.SetScheduleInput;
import com.merqo.integration.IntegrationClient;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.inventory.InventoryCommand;
import com.merqo.inventory.InventoryPolicy;
import com.merqo.inventory.InventoryPolicyRepository;
import com.merqo.inventory.InventoryService;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.domain.MovementType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.Order;
import com.merqo.orders.OrderIntakeService;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.OrderStatusHistory;
import com.merqo.orders.OrderStatusHistoryRepository;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.pos.ApprovalService;
import com.merqo.pos.CashSession;
import com.merqo.pos.CashSessionRepository;
import com.merqo.pos.CashSessionService;
import com.merqo.pos.CashSessionStatus;
import com.merqo.pos.SaleRepository;
import com.merqo.pos.SaleService;
import com.merqo.tenancy.TenantContext;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Seeds Phase 8 finance, multi-month cost/allocation/capital history, 60-day multi-branch POS &
 * online sales depth (~125 POS sales & ~51 online orders total with existing contributors), and
 * concrete triggers for all 15 Action Center rules when {@code DEMO_MODE=true}.
 *
 * <p>Back-dated data does NOT mutate Phase 2 variant cost history; dedicated finance demo variants
 * cover clearance/dead-stock/low-stock insight cases cleanly without colliding with Phase 2–7
 * integration tests.
 */
@Component
@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")
public class DemoFinanceContributor implements DemoDataContributor {

    private static final String DEMO_PIN = "1234";
    private static final String CAPITAL_NOTE_INVEST = "Initial capital & showroom fixtures (demo)";
    private static final String CAPITAL_NOTE_DRAW = "Owner quarterly draw (demo)";
    private static final String ALLOC_NOTE_CUSTOM = "Q1 custom store-size allocation (demo)";
    private static final String ALLOC_NOTE_EQUAL = "Switch to equal location split (demo)";
    private static final String COST_DEMO_MARKER = "[Demo] ";

    private final AppUserRepository userRepository;
    private final LocationRepository locationRepository;
    private final PermissionService permissionService;
    private final CategoryRepository categoryRepository;
    private final BrandRepository brandRepository;
    private final ProductRepository productRepository;
    private final ProductVariantRepository variantRepository;
    private final VariantBarcodeRepository barcodeRepository;
    private final VariantPriceHistoryRepository priceHistoryRepository;
    private final VariantCostHistoryRepository costHistoryRepository;
    private final InventoryService inventoryService;
    private final InventoryPolicyRepository policyRepository;
    private final ApprovalService approvalService;
    private final CashSessionService cashSessionService;
    private final CashSessionRepository cashSessionRepository;
    private final SaleService saleService;
    private final SaleRepository saleRepository;
    private final IntegrationClientRepository clientRepository;
    private final OrderIntakeService orderIntakeService;
    private final OrderRepository orderRepository;
    private final OrderStatusHistoryRepository statusHistoryRepository;
    private final CostCategoryRepository costCategoryRepository;
    private final CostScheduleVersionRepository scheduleVersionRepository;
    private final AllocationRuleVersionRepository allocationRuleRepository;
    private final CapitalEntryRepository capitalEntryRepository;
    private final CostService costService;
    private final AllocationService allocationService;
    private final CapitalService capitalService;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public DemoFinanceContributor(
            AppUserRepository userRepository,
            LocationRepository locationRepository,
            PermissionService permissionService,
            CategoryRepository categoryRepository,
            BrandRepository brandRepository,
            ProductRepository productRepository,
            ProductVariantRepository variantRepository,
            VariantBarcodeRepository barcodeRepository,
            VariantPriceHistoryRepository priceHistoryRepository,
            VariantCostHistoryRepository costHistoryRepository,
            InventoryService inventoryService,
            InventoryPolicyRepository policyRepository,
            ApprovalService approvalService,
            CashSessionService cashSessionService,
            CashSessionRepository cashSessionRepository,
            SaleService saleService,
            SaleRepository saleRepository,
            IntegrationClientRepository clientRepository,
            OrderIntakeService orderIntakeService,
            OrderRepository orderRepository,
            OrderStatusHistoryRepository statusHistoryRepository,
            CostCategoryRepository costCategoryRepository,
            CostScheduleVersionRepository scheduleVersionRepository,
            AllocationRuleVersionRepository allocationRuleRepository,
            CapitalEntryRepository capitalEntryRepository,
            CostService costService,
            AllocationService allocationService,
            CapitalService capitalService,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            Clock clock) {
        this.userRepository = userRepository;
        this.locationRepository = locationRepository;
        this.permissionService = permissionService;
        this.categoryRepository = categoryRepository;
        this.brandRepository = brandRepository;
        this.productRepository = productRepository;
        this.variantRepository = variantRepository;
        this.barcodeRepository = barcodeRepository;
        this.priceHistoryRepository = priceHistoryRepository;
        this.costHistoryRepository = costHistoryRepository;
        this.inventoryService = inventoryService;
        this.policyRepository = policyRepository;
        this.approvalService = approvalService;
        this.cashSessionService = cashSessionService;
        this.cashSessionRepository = cashSessionRepository;
        this.saleService = saleService;
        this.saleRepository = saleRepository;
        this.clientRepository = clientRepository;
        this.orderIntakeService = orderIntakeService;
        this.orderRepository = orderRepository;
        this.statusHistoryRepository = statusHistoryRepository;
        this.costCategoryRepository = costCategoryRepository;
        this.scheduleVersionRepository = scheduleVersionRepository;
        this.allocationRuleRepository = allocationRuleRepository;
        this.capitalEntryRepository = capitalEntryRepository;
        this.costService = costService;
        this.allocationService = allocationService;
        this.capitalService = capitalService;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    public int order() {
        return 90;
    }

    @Override
    public void seed() {
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        AppUser mgrDm = userRepository.findByDemoKey("manager-dm").orElseThrow();
        AppUser mgrUt = userRepository.findByDemoKey("manager-ut").orElseThrow();
        AppUser cashier = userRepository.findByDemoKey("cashier").orElseThrow();
        AccessContext ownerCtx = permissionService.buildContext(owner);
        AccessContext mgrDmCtx = permissionService.buildContext(mgrDm);
        AccessContext mgrUtCtx = permissionService.buildContext(mgrUt);

        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location mp = locationRepository.findByCodeIgnoreCase("MP").orElseThrow();
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();

        Instant now = BusinessTime.now(clock);
        LocalDate today = BusinessTime.today(clock);

        // 1. Dedicated Phase 8 catalog SKUs so Phase 2 variant prices & costs remain untouched
        ProductVariant clearanceVar =
                ensureSpecialVariant(
                        "fin-demo-prod-clearance",
                        "CL-900",
                        "Season Clearance Belt",
                        "fin-demo-var-clearance",
                        "CL-900-BELT",
                        "Tan",
                        "Std",
                        new BigDecimal("350.00"),
                        new BigDecimal("450.00"),
                        now);
        ProductVariant archiveVar =
                ensureSpecialVariant(
                        "fin-demo-prod-archive",
                        "AR-800",
                        "Woven Heritage Scarf",
                        "fin-demo-var-archive",
                        "AR-800-SCARF",
                        "Indigo",
                        "One",
                        new BigDecimal("1200.00"),
                        new BigDecimal("600.00"),
                        now.minus(80, ChronoUnit.DAYS));
        ProductVariant socksVar =
                ensureSpecialVariant(
                        "fin-demo-prod-socks",
                        "SK-700",
                        "Ankle Crew Socks",
                        "fin-demo-var-socks",
                        "SK-700-BLK",
                        "Black",
                        "Free",
                        new BigDecimal("350.00"),
                        new BigDecimal("180.00"),
                        now);

        ensureInsightInventory(owner, dm, mp, ut, clearanceVar, archiveVar, socksVar, now);

        // 2. Top up existing Phase 2 SKU stock before recording 60-day POS sales
        ProductVariant teeBlack = variantRepository.findByDemoKey("var-tee-black").orElseThrow();
        ProductVariant teeWhite = variantRepository.findByDemoKey("var-tee-white").orElseThrow();
        ProductVariant teeBlue = variantRepository.findByDemoKey("var-tee-blue").orElseThrow();
        ProductVariant hoodieM = variantRepository.findByDemoKey("var-hoodie-m").orElseThrow();
        ProductVariant hoodieL = variantRepository.findByDemoKey("var-hoodie-l").orElseThrow();
        ProductVariant jeans30 = variantRepository.findByDemoKey("var-jeans-30").orElseThrow();
        ProductVariant jeans32 = variantRepository.findByDemoKey("var-jeans-32").orElseThrow();
        ProductVariant jeans34 = variantRepository.findByDemoKey("var-jeans-34").orElseThrow();
        ProductVariant sneaker40 = variantRepository.findByDemoKey("var-sneaker-40").orElseThrow();
        ProductVariant sneaker42 = variantRepository.findByDemoKey("var-sneaker-42").orElseThrow();
        ProductVariant necklaceG = variantRepository.findByDemoKey("var-necklace-g").orElseThrow();

        List<ProductVariant> coreVariants =
                List.of(
                        teeBlack, teeWhite, teeBlue, hoodieM, hoodieL, jeans30, jeans32, jeans34,
                        sneaker40, sneaker42, necklaceG);

        if (saleRepository.findByDemoKey("fin-demo-sale-100").isEmpty()) {
            for (Location loc : List.of(dm, mp, ut, wh)) {
                for (ProductVariant v : coreVariants) {
                    ensureAvailableAtLeast(loc.getId(), v.getId(), 260, owner.getId());
                }
            }
        }

        // 3. Seed 100 back-dated POS sales over days -59..-1 across DM, MP, UT (including margin
        // drop)
        seedHistoricalPosSales(
                mgrDmCtx,
                mgrUtCtx,
                dm,
                mp,
                ut,
                List.of(
                        teeBlack, teeWhite, hoodieM, jeans30, jeans32, sneaker40, sneaker42,
                        necklaceG),
                jeans34,
                now);

        // 4. Seed 4-month cost schedules & monthly entries, rent bump, unconfirmed current month,
        //    central costs, 2 allocation rules (CUSTOM_PERCENT -> EQUAL), and 2 capital entries
        seedCostsAllocationAndCapital(
                ownerCtx, owner, mgrDm, mgrUt, cashier, dm, mp, ut, wh, today);

        // 5. Seed flagged shrinkage adjustment at UT (UNUSUAL_ADJUSTMENT + reinforces WEAK_BRANCH)
        seedFlaggedAdjustment(owner, ut, sneaker40, now);

        // 6. Seed 14 additional historical online orders across WH + DM/MP/UT branches, deliveries
        //    with automatic COD & settlements, refusals, follow-up, payment overdue, COD gap &
        // shipping exception
        IntegrationClient webshop =
                clientRepository
                        .findByDemoKey(DemoSimulatorController.DEMO_CLIENT_KEY)
                        .orElse(null);
        if (webshop != null) {
            seedHistoricalOnlineOrders(
                    webshop, owner, wh, dm, mp, ut, teeBlack, hoodieM, jeans32, sneaker42, now,
                    today);
        }
    }

    private ProductVariant ensureSpecialVariant(
            String prodDemoKey,
            String prodCode,
            String prodName,
            String varDemoKey,
            String sku,
            String color,
            String size,
            BigDecimal price,
            BigDecimal cost,
            Instant ts) {
        Optional<ProductVariant> existingVar = variantRepository.findByDemoKey(varDemoKey);
        if (existingVar.isPresent()) {
            return existingVar.get();
        }
        Product product =
                productRepository
                        .findByDemoKey(prodDemoKey)
                        .orElseGet(
                                () -> {
                                    UUID catId =
                                            categoryRepository
                                                    .findByDemoKey("cat-apparel-top")
                                                    .map(Category::getId)
                                                    .orElse(null);
                                    UUID brandId =
                                            brandRepository
                                                    .findByNameIgnoreCase("Northline")
                                                    .map(Brand::getId)
                                                    .orElse(null);
                                    Product p =
                                            new Product(
                                                    UUID.randomUUID(),
                                                    prodCode,
                                                    prodName,
                                                    catId,
                                                    brandId,
                                                    ts);
                                    p.setDemoKey(prodDemoKey);
                                    return productRepository.save(p);
                                });
        ProductVariant variant =
                new ProductVariant(
                        UUID.randomUUID(), product.getId(), sku, color, size, null, price, ts);
        variant.setDemoKey(varDemoKey);
        variantRepository.save(variant);

        barcodeRepository.save(
                new VariantBarcode(
                        UUID.randomUUID(),
                        "890" + sku.replace("-", "") + "99",
                        variant.getId(),
                        VariantBarcode.Kind.PRIMARY,
                        ts,
                        null));
        priceHistoryRepository.save(
                new VariantPriceHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        price,
                        ts,
                        VariantPriceHistory.SourceType.IMPORT,
                        null,
                        null,
                        ts));
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        cost,
                        ts,
                        VariantCostHistory.SourceType.IMPORT,
                        null,
                        null,
                        ts));
        return variant;
    }

    private void ensureInsightInventory(
            AppUser owner,
            Location dm,
            Location mp,
            Location ut,
            ProductVariant clearanceVar,
            ProductVariant archiveVar,
            ProductVariant socksVar,
            Instant now) {
        // BELOW_COST_PRICE stock at DM
        if (inventoryService.balanceOf(dm.getId(), clearanceVar.getId()) == null) {
            inventoryService.receive(
                    new InventoryCommand(
                            dm.getId(),
                            clearanceVar.getId(),
                            10,
                            MovementType.OPENING_BALANCE,
                            "FIN_DEMO_SEED",
                            null,
                            null,
                            "Demo clearance item",
                            new BigDecimal("450.00"),
                            owner.getId(),
                            null));
        }
        // DEAD_STOCK at UT (append-only movement inserted directly at 75 days ago, never sold)
        if (inventoryService.balanceOf(ut.getId(), archiveVar.getId()) == null) {
            Instant oldAt = now.minus(75, ChronoUnit.DAYS);
            UUID businessId = TenantContext.require();
            jdbc.update(
                    """
                    INSERT INTO inventory_balances (business_id, id, location_id, variant_id, on_hand, reserved, in_inspection, updated_at)
                    VALUES (?, ?, ?, ?, 12, 0, 0, ?)
                    ON CONFLICT (business_id, location_id, variant_id) DO NOTHING
                    """,
                    businessId,
                    UUID.randomUUID(),
                    ut.getId(),
                    archiveVar.getId(),
                    Timestamp.from(oldAt));
            jdbc.update(
                    """
                    INSERT INTO stock_movements
                        (business_id, id, location_id, variant_id, movement_type, quantity_delta, on_hand_after,
                         unit_cost, reference_type, note, created_by, created_at)
                    VALUES (?, ?, ?, ?, 'OPENING_BALANCE', 12, 12, 600.00, 'FIN_DEMO_SEED',
                            'Demo archive slow stock', ?, ?)
                    """,
                    businessId,
                    UUID.randomUUID(),
                    ut.getId(),
                    archiveVar.getId(),
                    owner.getId(),
                    Timestamp.from(oldAt));
        }
        // RESTOCK_NOW at MP (on_hand = 2 <= reorderPoint = 8)
        if (inventoryService.balanceOf(mp.getId(), socksVar.getId()) == null) {
            inventoryService.receive(
                    new InventoryCommand(
                            mp.getId(),
                            socksVar.getId(),
                            2,
                            MovementType.OPENING_BALANCE,
                            "FIN_DEMO_SEED",
                            null,
                            null,
                            "Demo low-stock SKU",
                            new BigDecimal("180.00"),
                            owner.getId(),
                            null));
        }
        if (policyRepository.findByLocationIdAndVariantId(mp.getId(), socksVar.getId()).isEmpty()) {
            policyRepository.save(
                    new InventoryPolicy(
                            UUID.randomUUID(), mp.getId(), socksVar.getId(), 8, 40, 2, now));
        }
    }

    private void ensureAvailableAtLeast(
            UUID locationId, UUID variantId, int targetAvail, UUID actorId) {
        StockBalance balance = inventoryService.balanceOf(locationId, variantId);
        int currentAvail = balance == null ? 0 : balance.getAvailable();
        if (currentAvail < targetAvail) {
            inventoryService.receive(
                    new InventoryCommand(
                            locationId,
                            variantId,
                            targetAvail - currentAvail,
                            MovementType.OPENING_BALANCE,
                            "FIN_DEMO_SEED",
                            null,
                            null,
                            "Phase 8 60-day demo sales stock cover",
                            null,
                            actorId,
                            null));
        }
    }

    private void seedHistoricalPosSales(
            AccessContext mgrDmCtx,
            AccessContext mgrUtCtx,
            Location dm,
            Location mp,
            Location ut,
            List<ProductVariant> mixVariants,
            ProductVariant marginDropVariant,
            Instant now) {
        if (saleRepository.findByDemoKey("fin-demo-sale-100").isPresent()) {
            return;
        }
        String[] methods = {"CASH", "BKASH", "NAGAD", "CARD"};
        int counter = 1;

        // 8 weekly windows covering days -59..-4 across DM (36 + 4 margin = 40), MP (35), UT (25) =
        // 100 sales. Open and close each location's session sequentially per actor.
        for (int w = 0; w < 8; w++) {
            int openDaysAgo = 59 - w * 7;
            int closeDaysAgo = Math.max(2, openDaysAgo - 6);
            Instant closeAt = now.minus(closeDaysAgo, ChronoUnit.DAYS).plus(22, ChronoUnit.HOURS);

            // 1. DM session
            Instant dmOpenAt = now.minus(openDaysAgo, ChronoUnit.DAYS);
            UUID dmSess =
                    UUID.fromString(
                            cashSessionService
                                    .openForDemo(
                                            mgrDmCtx,
                                            dm.getId(),
                                            new BigDecimal("5000.00"),
                                            dmOpenAt,
                                            "fin-demo-sess-dm-" + w)
                                    .get("id")
                                    .toString());
            int dmCount = w < 4 ? 5 : 4;
            for (int j = 0; j < dmCount; j++) {
                ProductVariant v = mixVariants.get((counter + j) % mixVariants.size());
                int qty = (j % 3 == 0) ? 2 : 1;
                Instant saleAt = dmOpenAt.plus(j * 18L + 3L, ChronoUnit.HOURS);
                String method = methods[counter % methods.length];
                createOneDemoSale(
                        mgrDmCtx, dm.getId(), v, qty, null, null, null, method, saleAt, counter++);
            }
            if (w == 2) {
                for (int k = 0; k < 2; k++) {
                    Instant ts = dmOpenAt.plus(k * 12L + 5L, ChronoUnit.HOURS);
                    createOneDemoSale(
                            mgrDmCtx,
                            dm.getId(),
                            marginDropVariant,
                            3,
                            null,
                            null,
                            null,
                            "CARD",
                            ts,
                            counter++);
                }
            } else if (w == 7) {
                for (int k = 0; k < 2; k++) {
                    Instant ts = dmOpenAt.plus(k * 12L + 5L, ChronoUnit.HOURS);
                    String token =
                            approvalService
                                    .issueApprovalToken(
                                            mgrDmCtx,
                                            dm.getId(),
                                            DEMO_PIN,
                                            new BigDecimal("40"),
                                            Clock.fixed(ts, BusinessTime.BUSINESS_ZONE))
                                    .get("approvalToken")
                                    .toString();
                    createOneDemoSale(
                            mgrDmCtx,
                            dm.getId(),
                            marginDropVariant,
                            3,
                            DiscountType.PERCENT,
                            new BigDecimal("35"),
                            token,
                            "CASH",
                            ts,
                            counter++);
                }
            }
            closeDemoSessionIfOpen(mgrDmCtx, dmSess, closeAt);

            // 2. MP session (same manager-dm actor after closing DM session)
            Instant mpOpenAt = now.minus(openDaysAgo, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS);
            UUID mpSess =
                    UUID.fromString(
                            cashSessionService
                                    .openForDemo(
                                            mgrDmCtx,
                                            mp.getId(),
                                            new BigDecimal("4000.00"),
                                            mpOpenAt,
                                            "fin-demo-sess-mp-" + w)
                                    .get("id")
                                    .toString());
            int mpCount = (w >= 3 && w <= 5) ? 5 : 4;
            for (int j = 0; j < mpCount; j++) {
                ProductVariant v = mixVariants.get((counter + j + 2) % mixVariants.size());
                int qty = (j % 4 == 0) ? 2 : 1;
                Instant saleAt = mpOpenAt.plus(j * 16L + 4L, ChronoUnit.HOURS);
                String method = methods[counter % methods.length];
                createOneDemoSale(
                        mgrDmCtx, mp.getId(), v, qty, null, null, null, method, saleAt, counter++);
            }
            closeDemoSessionIfOpen(mgrDmCtx, mpSess, closeAt);

            // 3. UT session (manager-ut actor)
            Instant utOpenAt = now.minus(openDaysAgo, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS);
            UUID utSess =
                    UUID.fromString(
                            cashSessionService
                                    .openForDemo(
                                            mgrUtCtx,
                                            ut.getId(),
                                            new BigDecimal("3000.00"),
                                            utOpenAt,
                                            "fin-demo-sess-ut-" + w)
                                    .get("id")
                                    .toString());
            int utCount = (w == 7) ? 4 : 3;
            for (int j = 0; j < utCount; j++) {
                ProductVariant v = mixVariants.get((counter + j + 4) % 3);
                Instant saleAt = utOpenAt.plus(j * 20L + 2L, ChronoUnit.HOURS);
                String method = methods[counter % methods.length];
                createOneDemoSale(
                        mgrUtCtx, ut.getId(), v, 1, null, null, null, method, saleAt, counter++);
            }
            closeDemoSessionIfOpen(mgrUtCtx, utSess, closeAt);
        }
    }

    private void createOneDemoSale(
            AccessContext actorCtx,
            UUID locationId,
            ProductVariant variant,
            int qty,
            DiscountType discountType,
            BigDecimal discountValue,
            String approvalToken,
            String method,
            Instant saleAt,
            int index) {
        String key = String.format("fin-demo-sale-%03d", index);
        BigDecimal tendered =
                "CASH".equals(method)
                        ? variant.getSellingPrice()
                                .multiply(BigDecimal.valueOf(qty))
                                .add(new BigDecimal("500.00"))
                        : null;
        String ref = "CASH".equals(method) ? null : "FD" + String.format("%06d", index);
        saleService.createSaleForDemo(
                actorCtx,
                new SaleService.CreateSaleCommand(
                        locationId,
                        List.of(
                                new SaleService.SaleLineCommand(
                                        variant.getId(), qty, discountType, discountValue)),
                        null,
                        null,
                        approvalToken,
                        new SaleService.PaymentCommand(method, tendered, ref),
                        key,
                        null),
                saleAt,
                key);
    }

    private void closeDemoSessionIfOpen(AccessContext actorCtx, UUID sessionId, Instant closedAt) {
        CashSession session = cashSessionRepository.findById(sessionId).orElseThrow();
        if (session.getStatus() == CashSessionStatus.CLOSED) {
            return;
        }
        Map<String, Object> summary = cashSessionService.summary(actorCtx, sessionId);
        BigDecimal expectedCash = new BigDecimal(summary.get("expectedCash").toString());
        cashSessionService.closeForDemo(
                actorCtx, sessionId, expectedCash, null, null, null, null, closedAt);
    }

    private void seedCostsAllocationAndCapital(
            AccessContext ownerCtx,
            AppUser owner,
            AppUser mgrDm,
            AppUser mgrUt,
            AppUser cashier,
            Location dm,
            Location mp,
            Location ut,
            Location wh,
            LocalDate today) {
        CostMonth m3 = CostMonth.of(today.minusMonths(3));
        CostMonth m2 = CostMonth.of(today.minusMonths(2));
        CostMonth m1 = CostMonth.of(today.minusMonths(1));
        CostMonth cur = CostMonth.of(today);

        boolean alreadySeededCosts =
                scheduleVersionRepository.findAll().stream()
                        .anyMatch(
                                s ->
                                        s.getNote() != null
                                                && s.getNote().startsWith(COST_DEMO_MARKER));
        if (!alreadySeededCosts) {
            CostCategoryEntity rent = cat("RENT");
            CostCategoryEntity mgrPay = cat("MANAGER_PAY");
            CostCategoryEntity staffPay = cat("STAFF_PAY");
            CostCategoryEntity elec = cat("ELECTRICITY");
            CostCategoryEntity internet = cat("INTERNET");
            CostCategoryEntity water = cat("WATER");
            CostCategoryEntity pkg = cat("PACKAGING");
            CostCategoryEntity trans = cat("TRANSPORT");
            CostCategoryEntity mktg = cat("MARKETING");
            CostCategoryEntity other = cat("OTHER");

            // Schedules starting at M-3 (DM Rent increases at M-1; current month RENT remains
            // schedule-only = unconfirmed)
            setSchedule(ownerCtx, dm.getId(), rent, null, m3, "45000.00", "Q1 DM showroom lease");
            setSchedule(
                    ownerCtx, dm.getId(), rent, null, m1, "52000.00", "DM lease annual step-up");
            setSchedule(ownerCtx, mp.getId(), rent, null, m3, "28000.00", "MP branch lease");
            setSchedule(
                    ownerCtx, ut.getId(), rent, null, m3, "85000.00", "UT flagship showroom lease");
            setSchedule(
                    ownerCtx, wh.getId(), rent, null, m3, "22000.00", "WH fulfillment hub lease");

            // Confirm M-3..M-1 actual entries for RENT, keeping current month `cur` UNCONFIRMED
            for (CostMonth m : List.of(m3, m2)) {
                setEntry(ownerCtx, dm.getId(), rent, null, m, "45000.00", "DM rent paid");
            }
            setEntry(ownerCtx, dm.getId(), rent, null, m1, "52000.00", "DM renewed rent paid");
            for (CostMonth m : List.of(m3, m2, m1)) {
                setEntry(ownerCtx, mp.getId(), rent, null, m, "28000.00", "MP rent paid");
                setEntry(ownerCtx, ut.getId(), rent, null, m, "85000.00", "UT rent paid");
                setEntry(ownerCtx, wh.getId(), rent, null, m, "22000.00", "WH rent paid");
            }

            // Per-employee pay schedules (owner-only visible; M-3..M-1 confirmed, cur
            // schedule-only)
            setSchedule(
                    ownerCtx,
                    dm.getId(),
                    mgrPay,
                    mgrDm.getId(),
                    m3,
                    "40000.00",
                    "DM manager salary");
            setSchedule(
                    ownerCtx,
                    ut.getId(),
                    mgrPay,
                    mgrUt.getId(),
                    m3,
                    "38000.00",
                    "UT manager salary");
            setSchedule(
                    ownerCtx,
                    dm.getId(),
                    staffPay,
                    cashier.getId(),
                    m3,
                    "22000.00",
                    "DM cashier pay");
            for (CostMonth m : List.of(m3, m2, m1)) {
                setEntry(
                        ownerCtx,
                        dm.getId(),
                        mgrPay,
                        mgrDm.getId(),
                        m,
                        "40000.00",
                        "Confirmed pay");
                setEntry(
                        ownerCtx,
                        ut.getId(),
                        mgrPay,
                        mgrUt.getId(),
                        m,
                        "38000.00",
                        "Confirmed pay");
                setEntry(
                        ownerCtx,
                        dm.getId(),
                        staffPay,
                        cashier.getId(),
                        m,
                        "22000.00",
                        "Confirmed pay");
            }

            // Variable costs across all 4 locations and last 4 months
            List<Location> allLocs = List.of(dm, mp, ut, wh);
            List<CostMonth> fourMonths = List.of(m3, m2, m1, cur);
            for (int li = 0; li < allLocs.size(); li++) {
                Location loc = allLocs.get(li);
                for (int mi = 0; mi < fourMonths.size(); mi++) {
                    CostMonth m = fourMonths.get(mi);
                    String note = "Monthly bill " + m;
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            elec,
                            null,
                            m,
                            String.valueOf(5500 + li * 800 + mi * 250),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            internet,
                            null,
                            m,
                            String.valueOf(2200 + li * 200),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            water,
                            null,
                            m,
                            String.valueOf(1100 + li * 150),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            pkg,
                            null,
                            m,
                            String.valueOf(1800 + li * 500),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            trans,
                            null,
                            m,
                            String.valueOf(2400 + li * 400),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            mktg,
                            null,
                            m,
                            String.valueOf(3000 + li * 300),
                            note);
                    setEntry(
                            ownerCtx,
                            loc.getId(),
                            other,
                            null,
                            m,
                            String.valueOf(1200 + li * 200),
                            note);
                }
            }

            // Shared central costs (locationId = null) across all 4 months
            for (int mi = 0; mi < fourMonths.size(); mi++) {
                CostMonth m = fourMonths.get(mi);
                setEntry(
                        ownerCtx,
                        null,
                        mktg,
                        null,
                        m,
                        String.valueOf(28000 + mi * 1500),
                        "Central brand & digital ads");
                setEntry(
                        ownerCtx,
                        null,
                        other,
                        null,
                        m,
                        "8000.00",
                        "Central admin & accounting tools");
            }
        }

        // 2 Allocation rules: CUSTOM_PERCENT at M-3 -> EQUAL at M-1
        List<String> existingNotes =
                allocationRuleRepository.findAllByOrderByEffectiveMonthDescSeqDesc().stream()
                        .map(r -> r.getNote() == null ? "" : r.getNote())
                        .toList();
        if (!existingNotes.contains(ALLOC_NOTE_CUSTOM)) {
            allocationService.saveRule(
                    ownerCtx,
                    new SaveRuleInput(
                            m3.toString(),
                            AllocationMethod.CUSTOM_PERCENT,
                            List.of(
                                    new SaveShareInput(dm.getId(), new BigDecimal("35.00")),
                                    new SaveShareInput(mp.getId(), new BigDecimal("25.00")),
                                    new SaveShareInput(ut.getId(), new BigDecimal("15.00")),
                                    new SaveShareInput(wh.getId(), new BigDecimal("25.00"))),
                            ALLOC_NOTE_CUSTOM));
        }
        if (!existingNotes.contains(ALLOC_NOTE_EQUAL)) {
            allocationService.saveRule(
                    ownerCtx,
                    new SaveRuleInput(
                            m1.toString(), AllocationMethod.EQUAL, List.of(), ALLOC_NOTE_EQUAL));
        }

        // 2 Capital entries: investment & withdrawal
        List<String> existingCapNotes =
                capitalEntryRepository.findAllByOrderByEntryDateDescSetAtDesc().stream()
                        .map(c -> c.getNote() == null ? "" : c.getNote())
                        .toList();
        if (!existingCapNotes.contains(CAPITAL_NOTE_INVEST)) {
            capitalService.record(
                    ownerCtx,
                    new RecordCapitalInput(
                            CapitalEntryType.INVESTMENT,
                            new BigDecimal("1500000.00"),
                            CAPITAL_NOTE_INVEST));
        }
        if (!existingCapNotes.contains(CAPITAL_NOTE_DRAW)) {
            capitalService.record(
                    ownerCtx,
                    new RecordCapitalInput(
                            CapitalEntryType.WITHDRAWAL,
                            new BigDecimal("120000.00"),
                            CAPITAL_NOTE_DRAW));
        }
    }

    private CostCategoryEntity cat(String code) {
        return costCategoryRepository.findByCodeIgnoreCase(code).orElseThrow();
    }

    private void setSchedule(
            AccessContext ownerCtx,
            UUID locId,
            CostCategoryEntity cat,
            UUID empId,
            CostMonth month,
            String amount,
            String note) {
        costService.setSchedule(
                ownerCtx,
                new SetScheduleInput(
                        locId,
                        cat.getId(),
                        empId,
                        month.toString(),
                        new BigDecimal(amount),
                        COST_DEMO_MARKER + note));
    }

    private void setEntry(
            AccessContext ownerCtx,
            UUID locId,
            CostCategoryEntity cat,
            UUID empId,
            CostMonth month,
            String amount,
            String note) {
        costService.setEntry(
                ownerCtx,
                new SetEntryInput(
                        locId,
                        cat.getId(),
                        empId,
                        month.toString(),
                        new BigDecimal(amount),
                        COST_DEMO_MARKER + note));
    }

    private void seedFlaggedAdjustment(
            AppUser owner, Location ut, ProductVariant sneaker40, Instant now) {
        Integer existing =
                jdbc.queryForObject(
                        "SELECT count(*) FROM stock_adjustments WHERE number = 'ADJ-FIN-DEMO-01'",
                        Integer.class);
        if (existing != null && existing > 0) {
            return;
        }
        Instant adjAt = now.minus(4, ChronoUnit.DAYS);
        UUID businessId = TenantContext.require();
        jdbc.update(
                """
                INSERT INTO stock_adjustments
                    (business_id, id, number, location_id, reason, note, is_flagged, total_value_at_cost, created_by, created_at)
                VALUES (?, ?, 'ADJ-FIN-DEMO-01', ?, 'DAMAGED', 'Water leak near back shelf (demo)', TRUE, 7600.00, ?, ?)
                """,
                businessId,
                UUID.randomUUID(),
                ut.getId(),
                owner.getId(),
                Timestamp.from(adjAt));
        jdbc.update(
                """
                INSERT INTO stock_movements
                    (business_id, id, location_id, variant_id, movement_type, quantity_delta, on_hand_after,
                     unit_cost, reference_type, note, created_by, created_at)
                VALUES (?, ?, ?, ?, 'ADJUSTMENT_OUT', -4, 180, 1900.00, 'STOCK_ADJUSTMENT',
                        'Demo flagged shrinkage', ?, ?)
                """,
                businessId,
                UUID.randomUUID(),
                ut.getId(),
                sneaker40.getId(),
                owner.getId(),
                Timestamp.from(adjAt));
    }

    private void seedHistoricalOnlineOrders(
            IntegrationClient client,
            AppUser owner,
            Location wh,
            Location dm,
            Location mp,
            Location ut,
            ProductVariant teeBlack,
            ProductVariant hoodieM,
            ProductVariant jeans32,
            ProductVariant sneaker42,
            Instant now,
            LocalDate today) {
        if (orderRepository.findByDemoKey("fin-demo-ord-14").isPresent()) {
            return;
        }

        // 6 DELIVERED orders spanning 55..6 days ago across WH + DM/MP/UT branch fulfilment
        Location[] deliverLocs = {wh, dm, mp, wh, dm, ut};
        ProductVariant[] deliverVars = {hoodieM, jeans32, teeBlack, sneaker42, hoodieM, teeBlack};
        int[] deliverDays = {54, 42, 33, 21, 12, 6};
        java.util.List<UUID> settleOrderIds = new java.util.ArrayList<>();
        java.util.List<BigDecimal> settleCods = new java.util.ArrayList<>();

        UUID businessId = TenantContext.require();
        for (int i = 0; i < 6; i++) {
            String key = String.format("fin-demo-ord-%02d", i + 1);
            Location fulLoc = deliverLocs[i];
            ProductVariant v = deliverVars[i];
            int qty = 2;
            Instant ordAt = now.minus(deliverDays[i], ChronoUnit.DAYS);
            UUID oid =
                    createOnlineOrderRow(
                            client,
                            wh,
                            v,
                            qty,
                            key,
                            "Nadia Rahman " + (i + 1),
                            "017550000" + (10 + i),
                            "House " + (10 + i) + ", Dhaka",
                            "Dhaka",
                            "COD",
                            "0.00",
                            ordAt);
            if (oid != null) {
                BigDecimal codAmt =
                        v.getSellingPrice()
                                .multiply(BigDecimal.valueOf(qty))
                                .add(new BigDecimal("60.00"));
                markOrderFulfilledAndDelivered(
                        oid, fulLoc.getId(), currentCost(v), owner, ordAt, OrderStatus.DELIVERED);
                jdbc.update(
                        "INSERT INTO cod_collections (business_id, id, order_id, courier, amount, collected_on, recorded_by) VALUES (?, ?, ?, 'PATHAO', ?, ?, ?)",
                        businessId,
                        UUID.randomUUID(),
                        oid,
                        codAmt,
                        Date.valueOf(today.minusDays(Math.max(1, deliverDays[i] - 2L))),
                        owner.getId());
                if (i < 4) {
                    settleOrderIds.add(oid);
                    settleCods.add(codAmt);
                }
            }
        }
        Integer existingBatch =
                jdbc.queryForObject(
                        "SELECT count(*) FROM courier_settlements WHERE settlement_number = 'STL-FIN-DEMO-01'",
                        Integer.class);
        if ((existingBatch == null || existingBatch == 0) && !settleOrderIds.isEmpty()) {
            BigDecimal feePerOrder = new BigDecimal("70.00");
            BigDecimal totalFees = feePerOrder.multiply(BigDecimal.valueOf(settleOrderIds.size()));
            BigDecimal totalNet = BigDecimal.ZERO;
            for (BigDecimal c : settleCods) {
                totalNet = totalNet.add(c.subtract(feePerOrder));
            }
            UUID settlementBatchId = UUID.randomUUID();
            jdbc.update(
                    """
                    INSERT INTO courier_settlements
                        (business_id, id, settlement_number, courier, reference, received_on, receive_method,
                         amount_received, fees_total, difference, difference_kind, recorded_by)
                    VALUES (?, ?, 'STL-FIN-DEMO-01', 'PATHAO', 'PATHAO-DEMO-BATCH', ?, 'BANK', ?, ?, 0, 'NONE', ?)
                    """,
                    businessId,
                    settlementBatchId,
                    Date.valueOf(today.minusDays(5)),
                    totalNet,
                    totalFees,
                    owner.getId());
            for (int i = 0; i < settleOrderIds.size(); i++) {
                BigDecimal cod = settleCods.get(i);
                jdbc.update(
                        """
                        INSERT INTO courier_settlement_lines
                            (business_id, id, settlement_id, order_id, cod_collected_amount, fee, net)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """,
                        businessId,
                        UUID.randomUUID(),
                        settlementBatchId,
                        settleOrderIds.get(i),
                        cod,
                        feePerOrder,
                        cod.subtract(feePerOrder));
            }
        }

        // Orders 07..09: 3 prior REFUSED orders for same phone (+8801788990011) + Order 10
        // PENDING_CONFIRMATION (32h old)
        for (int r = 0; r < 3; r++) {
            String key = String.format("fin-demo-ord-%02d", 7 + r);
            Instant refAt = now.minus(40 - r * 8L, ChronoUnit.DAYS);
            UUID oid =
                    createOnlineOrderRow(
                            client,
                            wh,
                            teeBlack,
                            1,
                            key,
                            "Farhan Kabir",
                            "01788990011",
                            "Mirpur 10, Dhaka",
                            "Dhaka",
                            "COD",
                            "0.00",
                            refAt);
            if (oid != null) {
                markOrderFulfilledAndDelivered(
                        oid, wh.getId(), currentCost(teeBlack), owner, refAt, OrderStatus.REFUSED);
            }
        }
        // Order 10: stale PENDING_CONFIRMATION on same high-refusal phone -> ORDER_FOLLOW_UP +
        // HIGH_REFUSAL_RISK
        createOnlineOrderRow(
                client,
                wh,
                hoodieM,
                1,
                "fin-demo-ord-10",
                "Farhan Kabir",
                "01788990011",
                "Mirpur 10, Dhaka",
                "Dhaka",
                "COD",
                "0.00",
                now.minus(32, ChronoUnit.HOURS));

        // Order 11: CANCELLED order
        UUID cancelId =
                createOnlineOrderRow(
                        client,
                        wh,
                        teeBlack,
                        1,
                        "fin-demo-ord-11",
                        "Tasnim Chowdhury",
                        "01766001122",
                        "Banani, Dhaka",
                        "Dhaka",
                        "COD",
                        "0.00",
                        now.minus(18, ChronoUnit.DAYS));
        if (cancelId != null) {
            Order o = orderRepository.findById(cancelId).orElseThrow();
            o.setStatus(OrderStatus.CANCELLED);
            o.setClosedAt(now.minus(17, ChronoUnit.DAYS));
            orderRepository.save(o);
            statusHistoryRepository.save(
                    new OrderStatusHistory(
                            UUID.randomUUID(),
                            cancelId,
                            OrderStatus.PENDING_CONFIRMATION,
                            OrderStatus.CANCELLED,
                            owner.getId(),
                            "demo-seeder",
                            "DEMO_HISTORY",
                            "Cancelled by customer",
                            now.minus(17, ChronoUnit.DAYS)));
        }

        // Order 12: ADVANCE_COD order with unverified advance payment 32h old -> PAYMENT_OVERDUE
        UUID payOdId =
                createOnlineOrderRow(
                        client,
                        wh,
                        teeBlack,
                        1,
                        "fin-demo-ord-12",
                        "Mehedi Hasan",
                        "01855443322",
                        "Uttara Sector 7, Dhaka",
                        "Dhaka",
                        "ADVANCE_COD",
                        "500.00",
                        now.minus(34, ChronoUnit.HOURS));
        if (payOdId != null) {
            jdbc.update(
                    """
                    INSERT INTO order_payments
                        (business_id, id, payment_number, order_id, method, amount, source, recorded_by, recorded_at)
                    VALUES (?, ?, 'PAY-FIN-DEMO-OD', ?, 'BKASH', 500.00, 'WEBSITE_CLAIM', ?, ?)
                    """,
                    businessId,
                    UUID.randomUUID(),
                    payOdId,
                    owner.getId(),
                    Timestamp.from(now.minus(32, ChronoUnit.HOURS)));
        }

        // Order 13: DELIVERED COD order with 10-day-old collection and NO settlement -> COD_GAP
        UUID codGapId =
                createOnlineOrderRow(
                        client,
                        wh,
                        hoodieM,
                        1,
                        "fin-demo-ord-13",
                        "Sadia Sultana",
                        "01922334455",
                        "Gulshan 2, Dhaka",
                        "Dhaka",
                        "COD",
                        "0.00",
                        now.minus(13, ChronoUnit.DAYS));
        if (codGapId != null) {
            markOrderFulfilledAndDelivered(
                    codGapId,
                    wh.getId(),
                    currentCost(hoodieM),
                    owner,
                    now.minus(13, ChronoUnit.DAYS),
                    OrderStatus.DELIVERED);
            jdbc.update(
                    "INSERT INTO cod_collections (business_id, id, order_id, courier, amount, collected_on, recorded_by) VALUES (?, ?, ?, 'PATHAO', 2260.00, ?, ?)",
                    businessId,
                    UUID.randomUUID(),
                    codGapId,
                    Date.valueOf(today.minusDays(10)),
                    owner.getId());
        }

        // Order 14: SHIPPED order with DELIVERY_FAILED latest shipment event -> SHIPPING_EXCEPTION
        UUID shpExcId =
                createOnlineOrderRow(
                        client,
                        wh,
                        jeans32,
                        1,
                        "fin-demo-ord-14",
                        "Tariqul Islam",
                        "01677889900",
                        "Chittagong",
                        "Chittagong",
                        "COD",
                        "0.00",
                        now.minus(5, ChronoUnit.DAYS));
        if (shpExcId != null) {
            markOrderFulfilledAndDelivered(
                    shpExcId,
                    wh.getId(),
                    currentCost(jeans32),
                    owner,
                    now.minus(5, ChronoUnit.DAYS),
                    OrderStatus.SHIPPED);
            UUID shipmentId = UUID.randomUUID();
            jdbc.update(
                    """
                    INSERT INTO shipments
                        (business_id, id, shipment_number, order_id, courier, source, consignment_id,
                         recipient_name, recipient_phone, recipient_address, cod_amount, booked_by, booked_at)
                    VALUES (?, ?, 'SHP-FIN-DEMO-EXC', ?, 'PATHAO', 'API', 'CON-FIN-EXC',
                            'Tariqul Islam', '01677889900', 'Chittagong', 2660.00, ?, ?)
                    """,
                    businessId,
                    shipmentId,
                    shpExcId,
                    owner.getId(),
                    Timestamp.from(now.minus(4, ChronoUnit.DAYS)));
            jdbc.update(
                    """
                    INSERT INTO shipment_events (business_id, id, shipment_id, status, raw_status, source, occurred_at)
                    VALUES (?, ?, ?, 'DELIVERY_FAILED', 'customer unreachable', 'COURIER_POLL', ?)
                    """,
                    businessId,
                    UUID.randomUUID(),
                    shipmentId,
                    Timestamp.from(now.minus(2, ChronoUnit.DAYS)));
        }
    }

    private BigDecimal currentCost(ProductVariant variant) {
        return costHistoryRepository
                .findLatest(variant.getId())
                .map(VariantCostHistory::getValue)
                .orElse(BigDecimal.ZERO);
    }

    private UUID createOnlineOrderRow(
            IntegrationClient client,
            Location wh,
            ProductVariant variant,
            int qty,
            String demoKey,
            String name,
            String phone,
            String address,
            String district,
            String paymentMode,
            String advanceStr,
            Instant createdAt) {
        if (orderRepository.findByDemoKey(demoKey).isPresent()) {
            return null;
        }
        BigDecimal unitPrice = variant.getSellingPrice();
        BigDecimal shipping = new BigDecimal("60.00");
        BigDecimal total = unitPrice.multiply(BigDecimal.valueOf(qty)).add(shipping);
        BigDecimal advance =
                "FULL_PREPAID".equals(paymentMode) ? total : new BigDecimal(advanceStr);
        BigDecimal cod = total.subtract(advance);

        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("externalOrderId", "FIN-" + demoKey.toUpperCase());
        payload.put("customerName", name);
        payload.put("phone", phone);
        payload.put("address", address);
        payload.put("district", district);
        payload.put(
                "lines",
                List.of(
                        Map.of(
                                "sku", variant.getSku(),
                                "quantity", qty,
                                "unitPrice", unitPrice.toPlainString())));
        payload.put("shippingFee", shipping.toPlainString());
        payload.put("discountTotal", "0.00");
        payload.put("total", total.toPlainString());
        payload.put("paymentMode", paymentMode);
        payload.put("advanceAmount", advance.toPlainString());
        payload.put("codAmount", cod.toPlainString());
        if (!"COD".equals(paymentMode)) {
            payload.put("claimedAdvanceMethod", "BKASH");
            payload.put("claimedAdvanceReference", "BK-" + demoKey.toUpperCase());
        }
        String raw = objectMapper.writeValueAsString(payload);
        UUID orderId = orderIntakeService.receiveOrder(client, raw, null).order().orderId();
        Order order = orderRepository.findById(orderId).orElseThrow();
        order.setDemoKey(demoKey);
        orderRepository.save(order);
        jdbc.update(
                "UPDATE orders SET created_at = ? WHERE id = ?",
                Timestamp.from(createdAt),
                orderId);
        return orderId;
    }

    private void markOrderFulfilledAndDelivered(
            UUID orderId,
            UUID fulfillmentLocId,
            BigDecimal unitCostSnapshot,
            AppUser actor,
            Instant orderCreatedAt,
            OrderStatus finalStatus) {
        Order o = orderRepository.findById(orderId).orElseThrow();
        o.setFulfillmentLocationId(fulfillmentLocId);
        o.setStatus(finalStatus);
        o.setConfirmedAt(orderCreatedAt.plus(2, ChronoUnit.HOURS));
        if (finalStatus == OrderStatus.DELIVERED || finalStatus == OrderStatus.REFUSED) {
            o.setClosedAt(orderCreatedAt.plus(2, ChronoUnit.DAYS));
        }
        orderRepository.save(o);

        jdbc.update(
                "UPDATE order_lines SET unit_cost_snapshot = ? WHERE order_id = ?",
                unitCostSnapshot,
                orderId);

        Instant shippedAt = orderCreatedAt.plus(1, ChronoUnit.DAYS);
        statusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        orderId,
                        OrderStatus.READY_TO_SHIP,
                        OrderStatus.SHIPPED,
                        actor.getId(),
                        "demo-seeder",
                        "DEMO_HISTORY",
                        "Historical ship event",
                        shippedAt));
        if (finalStatus == OrderStatus.DELIVERED || finalStatus == OrderStatus.REFUSED) {
            statusHistoryRepository.save(
                    new OrderStatusHistory(
                            UUID.randomUUID(),
                            orderId,
                            OrderStatus.SHIPPED,
                            finalStatus,
                            actor.getId(),
                            "demo-seeder",
                            "DEMO_HISTORY",
                            "Historical close event",
                            orderCreatedAt.plus(2, ChronoUnit.DAYS)));
        }
    }
}
