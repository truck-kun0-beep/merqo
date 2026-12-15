package com.merqo.demo;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.access.AccessContext;
import com.merqo.access.PermissionService;
import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.PurchaseOrderService;
import com.merqo.procurement.PurchaseOrderService.PoLineInput;
import com.merqo.procurement.PurchaseOrderService.SavePoInput;
import com.merqo.procurement.ReceivingService;
import com.merqo.procurement.ReceivingService.ReceiveInput;
import com.merqo.procurement.ReceivingService.ReceiveLineInput;
import com.merqo.procurement.SupplierLedgerService;
import com.merqo.procurement.SupplierLedgerService.AdjustmentInput;
import com.merqo.procurement.SupplierLedgerService.OpeningBalanceInput;
import com.merqo.procurement.SupplierLedgerService.PaymentInput;
import com.merqo.procurement.SupplierService;
import com.merqo.procurement.SupplierService.SaveSupplierInput;
import com.merqo.procurement.SupplierService.UpsertLinkInput;
import com.merqo.procurement.domain.SupplierPaymentMethod;
import com.merqo.procurement.persistence.PurchaseOrder;
import com.merqo.procurement.persistence.PurchaseOrderLine;
import com.merqo.procurement.persistence.PurchaseOrderLineRepository;
import com.merqo.procurement.persistence.PurchaseOrderRepository;
import com.merqo.procurement.persistence.Supplier;
import com.merqo.procurement.persistence.SupplierLedgerEntryRepository;
import com.merqo.procurement.persistence.SupplierRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Seeds Phase 7 procurement demo data (suppliers, categories, product links, 14 purchase orders
 * across all 7 states and all 4 locations, historical receipts with price changes, opening
 * balances, payments, and adjustments) through real services when {@code DEMO_MODE=true}.
 *
 * <p>All seeded receipts use back-dated timestamps strictly older than {@link
 * DemoCatalogContributor}'s Phase 2 cost rows so current variant costs are preserved while
 * historical price rises, falls, multi-supplier comparisons, and payables aging buckets are
 * populated deterministically.
 */
@Component
@ConditionalOnProperty(name = "merqo.demo-mode", havingValue = "true")
public class DemoProcurementContributor implements DemoDataContributor {

    private static final ZoneId DHAKA_ZONE = ZoneId.of("Asia/Dhaka");

    private final LocationRepository locationRepository;
    private final AppUserRepository userRepository;
    private final PermissionService permissionService;
    private final CategoryRepository categoryRepository;
    private final ProductVariantRepository variantRepository;
    private final SupplierRepository supplierRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository poLineRepository;
    private final SupplierLedgerEntryRepository ledgerEntryRepository;
    private final SupplierService supplierService;
    private final PurchaseOrderService purchaseOrderService;
    private final ReceivingService receivingService;
    private final SupplierLedgerService ledgerService;
    private final Clock clock;

    public DemoProcurementContributor(
            LocationRepository locationRepository,
            AppUserRepository userRepository,
            PermissionService permissionService,
            CategoryRepository categoryRepository,
            ProductVariantRepository variantRepository,
            SupplierRepository supplierRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository poLineRepository,
            SupplierLedgerEntryRepository ledgerEntryRepository,
            SupplierService supplierService,
            PurchaseOrderService purchaseOrderService,
            ReceivingService receivingService,
            SupplierLedgerService ledgerService,
            Clock clock) {
        this.locationRepository = locationRepository;
        this.userRepository = userRepository;
        this.permissionService = permissionService;
        this.categoryRepository = categoryRepository;
        this.variantRepository = variantRepository;
        this.supplierRepository = supplierRepository;
        this.purchaseOrderRepository = purchaseOrderRepository;
        this.poLineRepository = poLineRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.supplierService = supplierService;
        this.purchaseOrderService = purchaseOrderService;
        this.receivingService = receivingService;
        this.ledgerService = ledgerService;
        this.clock = clock;
    }

    @Override
    public int order() {
        return 80;
    }

    @Override
    @Transactional
    public void seed() {
        AppUser owner = userRepository.findByUsernameIgnoreCase("owner").orElse(null);
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElse(null);
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElse(null);
        Location mp = locationRepository.findByCodeIgnoreCase("MP").orElse(null);
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElse(null);
        if (owner == null || wh == null || dm == null || mp == null || ut == null) {
            return;
        }
        AccessContext ownerCtx = permissionService.buildContext(owner);

        // Categories & variants seeded by DemoCatalogContributor
        Category catApparel = categoryRepository.findByDemoKey("cat-apparel").orElse(null);
        Category catTop = categoryRepository.findByDemoKey("cat-apparel-top").orElse(null);
        Category catBottom = categoryRepository.findByDemoKey("cat-apparel-bottom").orElse(null);
        Category catShoes = categoryRepository.findByDemoKey("cat-shoes").orElse(null);
        Category catJewellery = categoryRepository.findByDemoKey("cat-jewellery").orElse(null);
        if (catTop == null || catBottom == null || catShoes == null || catJewellery == null) {
            return;
        }

        ProductVariant teeBlack = variantRepository.findByDemoKey("var-tee-black").orElse(null);
        ProductVariant teeWhite = variantRepository.findByDemoKey("var-tee-white").orElse(null);
        ProductVariant teeBlue = variantRepository.findByDemoKey("var-tee-blue").orElse(null);
        ProductVariant hoodieM = variantRepository.findByDemoKey("var-hoodie-m").orElse(null);
        ProductVariant hoodieL = variantRepository.findByDemoKey("var-hoodie-l").orElse(null);
        ProductVariant jeans30 = variantRepository.findByDemoKey("var-jeans-30").orElse(null);
        ProductVariant jeans32 = variantRepository.findByDemoKey("var-jeans-32").orElse(null);
        ProductVariant sneaker40 = variantRepository.findByDemoKey("var-sneaker-40").orElse(null);
        ProductVariant sneaker42 = variantRepository.findByDemoKey("var-sneaker-42").orElse(null);
        ProductVariant sneaker43 = variantRepository.findByDemoKey("var-sneaker-43").orElse(null);
        ProductVariant necklaceG = variantRepository.findByDemoKey("var-necklace-g").orElse(null);
        ProductVariant necklaceS = variantRepository.findByDemoKey("var-necklace-s").orElse(null);
        if (teeBlack == null
                || teeWhite == null
                || teeBlue == null
                || hoodieM == null
                || hoodieL == null
                || jeans30 == null
                || jeans32 == null
                || sneaker40 == null
                || sneaker42 == null
                || sneaker43 == null
                || necklaceG == null
                || necklaceS == null) {
            return;
        }

        // 1. Suppliers (6): shirts/tops, pants/bottoms, jewellery, shoes, mixed wholesaler, 1
        // inactive
        Supplier knitwear =
                ensureSupplier(
                        ownerCtx,
                        "demo-sup-knitwear",
                        "Dhaka Knitwear Ltd",
                        "Dhaka Knitwear Industries Ltd",
                        "Kamrul Hasan",
                        "01700000101",
                        "01700000101",
                        "sales@dhakaknitwear.example",
                        "Plot 14, BSCIC Industrial Area, Fatullah, Narayanganj",
                        "Primary knitwear & fleece partner",
                        30,
                        catApparel == null
                                ? List.of(catTop.getId())
                                : List.of(catApparel.getId(), catTop.getId()),
                        true);
        Supplier denim =
                ensureSupplier(
                        ownerCtx,
                        "demo-sup-denim",
                        "Narayanganj Denim Mill",
                        "Narayanganj Denim & Twill Co.",
                        "Tariq Aziz",
                        "01800000202",
                        "01800000202",
                        "orders@narayanganjdenim.example",
                        "Adamjee EPZ Road, Siddhirganj, Narayanganj",
                        "Stretch and raw denim specialist",
                        15,
                        List.of(catBottom.getId()),
                        true);
        Supplier jewels =
                ensureSupplier(
                        ownerCtx,
                        "demo-sup-jewels",
                        "Old Dhaka Jewels",
                        "Old Dhaka Artisans",
                        "Farhan Chowdhury",
                        "01900000303",
                        null,
                        "craft@olddhakajewels.example",
                        "Tanti Bazar Lane, Old Dhaka",
                        "Fine plated & sterling pieces",
                        45,
                        List.of(catJewellery.getId()),
                        true);
        Supplier footwear =
                ensureSupplier(
                        ownerCtx,
                        "demo-sup-footwear",
                        "Gazipur Footwear Works",
                        "Gazipur Footwear & Leather Ltd",
                        "Nusrat Jahan",
                        "01600000404",
                        "01600000404",
                        "dispatch@gazipurfootwear.example",
                        "Konabari Industrial Zone, Gazipur",
                        "Canvas and vulcanized footwear",
                        30,
                        List.of(catShoes.getId()),
                        true);
        Supplier wholesale =
                ensureSupplier(
                        ownerCtx,
                        "demo-sup-wholesale",
                        "Babu Bazar Wholesale Mart",
                        "Babu Bazar Trading Corp",
                        "Rafiqul Islam",
                        "01700000505",
                        "01800000505",
                        "wholesale@babubazar.example",
                        "Chawk Bazaar, Dhaka 1211",
                        "Multi-category backup wholesaler",
                        20,
                        List.of(catTop.getId(), catBottom.getId(), catShoes.getId()),
                        true);
        ensureSupplier(
                ownerCtx,
                "demo-sup-legacy",
                "Legacy Garment Traders",
                "Legacy Apparel Co.",
                "Monir Hossain",
                "029551234",
                null,
                null,
                "Motijheel C/A, Dhaka",
                "Discontinued vendor",
                30,
                catApparel == null ? List.of(catTop.getId()) : List.of(catApparel.getId()),
                false);

        // 2. Supplier-Variant links & preferred flags
        linkVariant(ownerCtx, knitwear, teeBlack, "DK-TE-BLK", "400.00", 7, true);
        linkVariant(ownerCtx, knitwear, teeWhite, "DK-TE-WHT", "400.00", 7, true);
        linkVariant(ownerCtx, knitwear, teeBlue, "DK-TE-BLU", "430.00", 7, true);
        linkVariant(ownerCtx, knitwear, hoodieM, "DK-HD-M", "1200.00", 10, true);
        linkVariant(ownerCtx, knitwear, hoodieL, "DK-HD-L", "1200.00", 10, true);

        linkVariant(ownerCtx, denim, jeans30, "ND-JN-30", "1500.00", 10, true);
        linkVariant(ownerCtx, denim, jeans32, "ND-JN-32", "1500.00", 10, true);

        linkVariant(ownerCtx, jewels, necklaceG, "OD-JW-G", "3100.00", 14, true);
        linkVariant(ownerCtx, jewels, necklaceS, "OD-JW-S", "2750.00", 14, true);

        linkVariant(ownerCtx, footwear, sneaker40, "GF-SN-40", "1900.00", 12, true);
        linkVariant(ownerCtx, footwear, sneaker42, "GF-SN-42", "1900.00", 12, true);
        linkVariant(ownerCtx, footwear, sneaker43, "GF-SN-43", "1980.00", 12, true);

        linkVariant(ownerCtx, wholesale, teeBlack, "BB-TE-BLK", "415.00", 5, false);
        linkVariant(ownerCtx, wholesale, jeans32, "BB-JN-32", "1540.00", 5, false);
        linkVariant(ownerCtx, wholesale, sneaker40, "BB-SN-40", "1950.00", 5, false);

        Instant now = Instant.now(clock);

        // 3. Opening balances for two suppliers (must happen before any ledger entries on empty
        // ledger)
        ensureOpeningBalance(
                ownerCtx,
                knitwear.getId(),
                "demo-led-open-knitwear",
                "OPENING_PAYABLE",
                "12000.00",
                "Opening payable brought forward from prior fiscal quarter",
                now.minus(88, ChronoUnit.DAYS));
        ensureOpeningBalance(
                ownerCtx,
                footwear.getId(),
                "demo-led-open-footwear",
                "OPENING_ADVANCE",
                "5000.00",
                "Prepaid mold deposit carried forward",
                now.minus(85, ChronoUnit.DAYS));

        // 4. 14 Purchase Orders across all 7 states and 4 locations over last 90 days
        // PO 01 (WH, RECEIVED, -85d -> -80d): older prices for teeBlack (340) & hoodieM (1300)
        seedReceivedPo(
                ownerCtx,
                "demo-po-01",
                knitwear.getId(),
                wh.getId(),
                "Initial seasonal knitwear batch",
                now.minus(85, ChronoUnit.DAYS),
                now.minus(80, ChronoUnit.DAYS),
                "DK-CH-0101",
                List.of(
                        new DemoPoLine(teeBlack.getId(), 20, "340.00", "340.00", null),
                        new DemoPoLine(hoodieM.getId(), 10, "1300.00", "1300.00", null)));

        // PO 02 (WH, RECEIVED, -80d -> -78d): older price for jeans32 (1450) & jeans30 (1500), due
        // -63d (OVERDUE_61_PLUS)
        seedReceivedPo(
                ownerCtx,
                "demo-po-02",
                denim.getId(),
                wh.getId(),
                "Core denim replenishment",
                now.minus(80, ChronoUnit.DAYS),
                now.minus(78, ChronoUnit.DAYS),
                "ND-CH-0201",
                List.of(
                        new DemoPoLine(jeans32.getId(), 15, "1450.00", "1450.00", null),
                        new DemoPoLine(jeans30.getId(), 10, "1500.00", "1500.00", null)));

        // PO 03 (DM, RECEIVED, -62d -> -60d): second supplier for jeans32 at 1540.00
        seedReceivedPo(
                ownerCtx,
                "demo-po-03",
                wholesale.getId(),
                dm.getId(),
                "Dhanmondi rush denim restock",
                now.minus(62, ChronoUnit.DAYS),
                now.minus(60, ChronoUnit.DAYS),
                "BB-CH-0301",
                List.of(new DemoPoLine(jeans32.getId(), 10, "1540.00", "1540.00", null)));

        // PO 04 (WH, RECEIVED, -58d -> -55d): older sneaker42 (1800) & sneaker43 (1980)
        seedReceivedPo(
                ownerCtx,
                "demo-po-04",
                footwear.getId(),
                wh.getId(),
                "Footwear opening lot",
                now.minus(58, ChronoUnit.DAYS),
                now.minus(55, ChronoUnit.DAYS),
                "GF-CH-0401",
                List.of(
                        new DemoPoLine(sneaker42.getId(), 12, "1800.00", "1800.00", null),
                        new DemoPoLine(sneaker43.getId(), 8, "1980.00", "1980.00", null)));

        // PO 05 (MP, RECEIVED, -50d -> -48d): older necklaceG (2900) & necklaceS (2750)
        seedReceivedPo(
                ownerCtx,
                "demo-po-05",
                jewels.getId(),
                mp.getId(),
                "Mirpur jewellery showcase lot",
                now.minus(50, ChronoUnit.DAYS),
                now.minus(48, ChronoUnit.DAYS),
                "OD-CH-0501",
                List.of(
                        new DemoPoLine(necklaceG.getId(), 6, "2900.00", "2900.00", null),
                        new DemoPoLine(necklaceS.getId(), 8, "2750.00", "2750.00", null)));

        // PO 06 (WH, RECEIVED, -35d -> -32d): price-variance note! teeBlack rises 340->400
        // (+17.65%), hoodieM falls 1300->1200 (-7.69%)
        seedReceivedPo(
                ownerCtx,
                "demo-po-06",
                knitwear.getId(),
                wh.getId(),
                "Mid-quarter restock with revised mill pricing",
                now.minus(35, ChronoUnit.DAYS),
                now.minus(32, ChronoUnit.DAYS),
                "DK-CH-0602",
                List.of(
                        new DemoPoLine(
                                teeBlack.getId(),
                                25,
                                "340.00",
                                "400.00",
                                "Cotton yarn surcharge approved at gate"),
                        new DemoPoLine(
                                hoodieM.getId(),
                                12,
                                "1300.00",
                                "1200.00",
                                "Seasonal volume rebate applied")));

        // PO 07 (UT, RECEIVED, -24d -> -22d): jeans32 newest price 1500.00 matches current cost
        seedReceivedPo(
                ownerCtx,
                "demo-po-07",
                denim.getId(),
                ut.getId(),
                "Uttara branch denim restock",
                now.minus(24, ChronoUnit.DAYS),
                now.minus(22, ChronoUnit.DAYS),
                "ND-CH-0702",
                List.of(new DemoPoLine(jeans32.getId(), 12, "1500.00", "1500.00", null)));

        // PO 08 (WH, RECEIVED, -17d -> -15d): sneaker42 newest price 1900.00 & DM necklaceG @
        // 3100.00 combined? Keep PO 08 for sneaker42 & add PO 09 for necklaceG!
        seedReceivedPo(
                ownerCtx,
                "demo-po-08",
                footwear.getId(),
                wh.getId(),
                "Sneaker replenishment",
                now.minus(17, ChronoUnit.DAYS),
                now.minus(15, ChronoUnit.DAYS),
                "GF-CH-0802",
                List.of(new DemoPoLine(sneaker42.getId(), 10, "1900.00", "1900.00", null)));

        // PO 09 (DM, RECEIVED, -11d -> -10d): necklaceG newest price 3100.00 matches current cost
        seedReceivedPo(
                ownerCtx,
                "demo-po-09",
                jewels.getId(),
                dm.getId(),
                "Dhanmondi gold pendant restock",
                now.minus(11, ChronoUnit.DAYS),
                now.minus(10, ChronoUnit.DAYS),
                "OD-CH-0902",
                List.of(new DemoPoLine(necklaceG.getId(), 5, "3100.00", "3100.00", null)));

        // PO 10 (WH, PARTIALLY_RECEIVED, -12d -> -8d)
        seedPartiallyReceivedPo(
                ownerCtx,
                "demo-po-10",
                knitwear.getId(),
                wh.getId(),
                now.minus(12, ChronoUnit.DAYS),
                now.minus(8, ChronoUnit.DAYS),
                teeWhite.getId(),
                teeBlue.getId());

        // PO 11 (MP, CLOSED_SHORT, -18d -> -14d)
        seedClosedShortPo(
                ownerCtx,
                "demo-po-11",
                wholesale.getId(),
                mp.getId(),
                now.minus(18, ChronoUnit.DAYS),
                now.minus(14, ChronoUnit.DAYS),
                teeBlack.getId());

        // PO 12 (UT, CANCELLED, -9d)
        seedCancelledPo(
                ownerCtx,
                "demo-po-12",
                footwear.getId(),
                ut.getId(),
                now.minus(9, ChronoUnit.DAYS),
                sneaker40.getId());

        // PO 13 (WH, SENT, -3d)
        seedSentPo(
                ownerCtx,
                "demo-po-13",
                knitwear.getId(),
                wh.getId(),
                now.minus(3, ChronoUnit.DAYS),
                hoodieL.getId());

        // PO 14 (DM, APPROVED, -2d) & PO 15? Let's keep 14 POs by making PO 14 DRAFT? Wait: spec
        // says "about 14 purchase orders in all states"! Having 15 (1 APPROVED + 1 DRAFT) ensures
        // EVERY ONE of the 7 states is present simultaneously!
        seedApprovedPo(
                ownerCtx,
                "demo-po-14",
                denim.getId(),
                dm.getId(),
                now.minus(2, ChronoUnit.DAYS),
                jeans30.getId());

        seedDraftPo(
                ownerCtx,
                "demo-po-15",
                jewels.getId(),
                wh.getId(),
                now.minus(1, ChronoUnit.DAYS),
                necklaceS.getId());

        // 5. Payments & adjustments (producing multi-bucket aging + 1 advance)
        ensurePayment(
                ownerCtx,
                knitwear.getId(),
                "demo-led-pay-knit-1",
                SupplierPaymentMethod.BKASH,
                "15000.00",
                "BKASH-DEMO-901",
                "Partial settlement against opening & early PO",
                now.minus(40, ChronoUnit.DAYS));
        ensureAdjustment(
                ownerCtx,
                knitwear.getId(),
                "demo-led-adj-knit-1",
                "CREDIT",
                "1500.00",
                "Credit memo for 4 minor stitching defects",
                now.minus(20, ChronoUnit.DAYS));
        ensurePayment(
                ownerCtx,
                denim.getId(),
                "demo-led-pay-denim-1",
                SupplierPaymentMethod.BANK,
                "25000.00",
                "EFT-DENIM-202",
                "Bank transfer settlement",
                now.minus(10, ChronoUnit.DAYS));
        ensurePayment(
                ownerCtx,
                jewels.getId(),
                "demo-led-pay-jewels-1",
                SupplierPaymentMethod.CASH,
                "15000.00",
                null,
                "Cash payment on Mirpur delivery",
                now.minus(4, ChronoUnit.DAYS));
        ensurePayment(
                ownerCtx,
                footwear.getId(),
                "demo-led-pay-foot-1",
                SupplierPaymentMethod.BANK,
                "60000.00",
                "EFT-FOOT-404",
                "Lump-sum settlement plus seasonal advance deposit",
                now.minus(5, ChronoUnit.DAYS));
    }

    private Supplier ensureSupplier(
            AccessContext ownerCtx,
            String demoKey,
            String name,
            String businessName,
            String contactName,
            String phone,
            String whatsappNumber,
            String email,
            String address,
            String notes,
            Integer paymentTermsDays,
            List<UUID> categoryIds,
            boolean active) {
        return supplierRepository
                .findByDemoKey(demoKey)
                .orElseGet(
                        () -> {
                            Map<String, Object> created =
                                    supplierService.createSupplier(
                                            ownerCtx,
                                            new SaveSupplierInput(
                                                    name,
                                                    businessName,
                                                    contactName,
                                                    phone,
                                                    whatsappNumber,
                                                    email,
                                                    address,
                                                    notes,
                                                    paymentTermsDays,
                                                    categoryIds,
                                                    demoKey));
                            UUID id = UUID.fromString(created.get("id").toString());
                            if (!active) {
                                supplierService.deactivateSupplier(ownerCtx, id);
                            }
                            return supplierRepository.findById(id).orElseThrow();
                        });
    }

    private void linkVariant(
            AccessContext ownerCtx,
            Supplier supplier,
            ProductVariant variant,
            String supplierSku,
            String agreedCost,
            int leadTimeDays,
            boolean preferred) {
        supplierService.upsertSupplierProduct(
                ownerCtx,
                supplier.getId(),
                variant.getId(),
                new UpsertLinkInput(
                        supplierSku, new BigDecimal(agreedCost), leadTimeDays, preferred));
    }

    private void ensureOpeningBalance(
            AccessContext ownerCtx,
            UUID supplierId,
            String demoKey,
            String type,
            String amount,
            String note,
            Instant at) {
        if (ledgerEntryRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        ledgerService.recordOpeningBalanceInternal(
                ownerCtx,
                supplierId,
                new OpeningBalanceInput(type, new BigDecimal(amount), note),
                at,
                demoKey);
    }

    private void ensurePayment(
            AccessContext ownerCtx,
            UUID supplierId,
            String demoKey,
            SupplierPaymentMethod method,
            String amount,
            String reference,
            String note,
            Instant at) {
        if (ledgerEntryRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        ledgerService.recordPaymentInternal(
                ownerCtx,
                supplierId,
                new PaymentInput(method, new BigDecimal(amount), reference, note, null),
                demoKey,
                at,
                demoKey);
    }

    private void ensureAdjustment(
            AccessContext ownerCtx,
            UUID supplierId,
            String demoKey,
            String direction,
            String amount,
            String note,
            Instant at) {
        if (ledgerEntryRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        ledgerService.recordAdjustmentInternal(
                ownerCtx,
                supplierId,
                new AdjustmentInput(direction, new BigDecimal(amount), note),
                demoKey,
                at,
                demoKey);
    }

    private void seedReceivedPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            String note,
            Instant orderedAt,
            Instant receivedAt,
            String challan,
            List<DemoPoLine> lines) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        List<PoLineInput> poLines =
                lines.stream()
                        .map(
                                l ->
                                        new PoLineInput(
                                                l.variantId(),
                                                l.quantity(),
                                                new BigDecimal(l.orderedCost())))
                        .toList();
        UUID poId =
                createApproveAndMaybeSend(
                        ownerCtx, demoKey, supplierId, locationId, note, orderedAt, poLines, true);

        List<PurchaseOrderLine> savedLines =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId);
        List<ReceiveLineInput> receiveLines = new java.util.ArrayList<>(savedLines.size());
        for (int i = 0; i < savedLines.size(); i++) {
            PurchaseOrderLine poLine = savedLines.get(i);
            DemoPoLine spec = lines.get(i);
            receiveLines.add(
                    new ReceiveLineInput(
                            poLine.getId(),
                            spec.quantity(),
                            new BigDecimal(spec.receivedCost()),
                            spec.varianceNote()));
        }
        receivingService.receiveInternal(
                ownerCtx,
                poId,
                new ReceiveInput(receiveLines, challan, note),
                demoKey + "-rec",
                receivedAt,
                demoKey + "-grn");
    }

    private void seedPartiallyReceivedPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            Instant receivedAt,
            UUID whiteTeeId,
            UUID blueTeeId) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        UUID poId =
                createApproveAndMaybeSend(
                        ownerCtx,
                        demoKey,
                        supplierId,
                        locationId,
                        "First carton received awaiting second carton",
                        orderedAt,
                        List.of(
                                new PoLineInput(whiteTeeId, 20, new BigDecimal("400.00")),
                                new PoLineInput(blueTeeId, 15, new BigDecimal("430.00"))),
                        true);
        List<PurchaseOrderLine> savedLines =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId);
        receivingService.receiveInternal(
                ownerCtx,
                poId,
                new ReceiveInput(
                        List.of(
                                new ReceiveLineInput(
                                        savedLines.get(0).getId(),
                                        10,
                                        new BigDecimal("400.00"),
                                        null),
                                new ReceiveLineInput(
                                        savedLines.get(1).getId(),
                                        5,
                                        new BigDecimal("430.00"),
                                        null)),
                        "DK-CH-1001",
                        "First carton delivered"),
                demoKey + "-rec",
                receivedAt,
                demoKey + "-grn");
    }

    private void seedClosedShortPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            Instant receivedAt,
            UUID blackTeeId) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        UUID poId =
                createApproveAndMaybeSend(
                        ownerCtx,
                        demoKey,
                        supplierId,
                        locationId,
                        "Mirpur short-closed batch",
                        orderedAt,
                        List.of(new PoLineInput(blackTeeId, 15, new BigDecimal("415.00"))),
                        true);
        PurchaseOrderLine poLine =
                poLineRepository.findByPurchaseOrderIdOrderByLineOrderAsc(poId).getFirst();
        receivingService.receiveInternal(
                ownerCtx,
                poId,
                new ReceiveInput(
                        List.of(
                                new ReceiveLineInput(
                                        poLine.getId(), 9, new BigDecimal("415.00"), null)),
                        "BB-CH-1101",
                        "First carton received before short close"),
                demoKey + "-rec",
                receivedAt,
                demoKey + "-grn");
        purchaseOrderService.closeShort(
                ownerCtx,
                poId,
                "Remaining 6 units discontinued by supplier",
                receivedAt.plus(1, ChronoUnit.DAYS));
    }

    private void seedCancelledPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            UUID sneaker40Id) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        UUID poId =
                createApproveAndMaybeSend(
                        ownerCtx,
                        demoKey,
                        supplierId,
                        locationId,
                        "Uttara display restock",
                        orderedAt,
                        List.of(new PoLineInput(sneaker40Id, 10, new BigDecimal("1900.00"))),
                        false);
        purchaseOrderService.cancel(
                ownerCtx,
                poId,
                "Branch shelf renovation delayed",
                "Cancelled before dispatch",
                orderedAt.plus(1, ChronoUnit.DAYS));
    }

    private void seedSentPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            UUID hoodieLId) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        createApproveAndMaybeSend(
                ownerCtx,
                demoKey,
                supplierId,
                locationId,
                "Sent via WhatsApp awaiting dispatch",
                orderedAt,
                List.of(new PoLineInput(hoodieLId, 10, new BigDecimal("1200.00"))),
                true);
    }

    private void seedApprovedPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            UUID jeans30Id) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        createApproveAndMaybeSend(
                ownerCtx,
                demoKey,
                supplierId,
                locationId,
                "Ready for supplier dispatch",
                orderedAt,
                List.of(new PoLineInput(jeans30Id, 12, new BigDecimal("1500.00"))),
                false);
    }

    private void seedDraftPo(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            Instant orderedAt,
            UUID necklaceSId) {
        if (purchaseOrderRepository.findByDemoKey(demoKey).isPresent()) {
            return;
        }
        LocalDate expected = orderedAt.plus(10, ChronoUnit.DAYS).atZone(DHAKA_ZONE).toLocalDate();
        purchaseOrderService.createDraftInternal(
                ownerCtx,
                new SavePoInput(
                        supplierId,
                        locationId,
                        expected,
                        "Draft jewellery order pending review",
                        PurchaseOrder.Source.MANUAL,
                        List.of(new PoLineInput(necklaceSId, 6, new BigDecimal("2750.00"))),
                        demoKey),
                orderedAt);
    }

    private UUID createApproveAndMaybeSend(
            AccessContext ownerCtx,
            String demoKey,
            UUID supplierId,
            UUID locationId,
            String note,
            Instant orderedAt,
            List<PoLineInput> lines,
            boolean markSent) {
        LocalDate expected = orderedAt.plus(7, ChronoUnit.DAYS).atZone(DHAKA_ZONE).toLocalDate();
        Map<String, Object> created =
                purchaseOrderService.createDraftInternal(
                        ownerCtx,
                        new SavePoInput(
                                supplierId,
                                locationId,
                                expected,
                                note,
                                PurchaseOrder.Source.MANUAL,
                                lines,
                                demoKey),
                        orderedAt);
        UUID poId = UUID.fromString(created.get("id").toString());
        purchaseOrderService.approve(ownerCtx, poId, orderedAt.plus(2, ChronoUnit.HOURS));
        if (markSent) {
            purchaseOrderService.markSent(
                    ownerCtx,
                    poId,
                    PurchaseOrder.SentVia.WHATSAPP,
                    "Dispatched via WhatsApp",
                    orderedAt.plus(4, ChronoUnit.HOURS));
        }
        return poId;
    }

    private record DemoPoLine(
            UUID variantId,
            int quantity,
            String orderedCost,
            String receivedCost,
            String varianceNote) {}
}
