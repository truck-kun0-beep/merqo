package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.access.LocationType;
import com.merqo.catalog.Brand;
import com.merqo.catalog.BrandRepository;
import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.Product;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantCostHistory;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.integration.IntegrationClient;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.integration.IntegrationKeyStartupCheck;
import com.merqo.integration.IntegrationProperties;
import com.merqo.integration.SecretCipher;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.OrderCostSnapshotBackfill;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.persistence.MockCourierState;
import com.merqo.shipping.persistence.MockCourierStateRepository;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.service.ShipmentStatusPoller;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.tenancy.TenantProvisioningService.ProvisionedBusiness;

/**
 * Verifies Slice E: scheduled and startup jobs iterate only {@code ACTIVE} businesses, bind and
 * clear {@link TenantContext} per business, never touch other businesses when run for one tenant,
 * and fail closed (do nothing) when {@link TenantContext} is unset.
 */
@SpringBootTest(properties = "merqo.demo-mode=false")
@ActiveProfiles("test")
@WithoutDefaultTenant
class TenantBackgroundJobsIntegrationTest {

    @Autowired private TenantProvisioningService provisioningService;
    @Autowired private BusinessRepository businessRepository;
    @Autowired private OrderCostSnapshotBackfill costSnapshotBackfill;
    @Autowired private ShipmentStatusPoller shipmentPoller;
    @Autowired private ShipmentTrackingService trackingService;
    @Autowired private IntegrationKeyStartupCheck integrationKeyStartupCheck;
    @Autowired private IntegrationClientRepository integrationClientRepository;
    @Autowired private SecretCipher secretCipher;
    @Autowired private LocationRepository locationRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository variantCostRepository;
    @Autowired private MockCourierStateRepository mockCourierStateRepository;
    @Autowired private ShipmentEventRepository shipmentEventRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private Clock clock;

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName(
            "background jobs fail closed when TenantContext is null, isolate per-business runs, and skip SUSPENDED businesses")
    void backgroundJobsFailClosedAndIsolateTenants() {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness bizA =
                provisioningService.createBusinessWithOwner(
                        "Job Alpha " + suffix,
                        "job-alpha-" + suffix,
                        "job.alpha." + suffix,
                        null,
                        "StrongPassJobA1!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness bizB =
                provisioningService.createBusinessWithOwner(
                        "Job Beta " + suffix,
                        "job-beta-" + suffix,
                        "job.beta." + suffix,
                        null,
                        "StrongPassJobB1!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness bizC =
                provisioningService.createBusinessWithOwner(
                        "Job Suspended " + suffix,
                        "job-susp-" + suffix,
                        "job.susp." + suffix,
                        null,
                        "StrongPassJobC1!",
                        "TRIAL",
                        false,
                        false);
        bizC.business().setStatus(Business.Status.SUSPENDED);
        businessRepository.save(bizC.business());

        TenantSeed seedA =
                seedBackfillAndShipmentFixture(bizA, "A-" + suffix, new BigDecimal("111.00"));
        TenantSeed seedB =
                seedBackfillAndShipmentFixture(bizB, "B-" + suffix, new BigDecimal("222.00"));
        TenantSeed seedC =
                seedBackfillAndShipmentFixture(bizC, "C-" + suffix, new BigDecimal("333.00"));

        // 1. Fail-closed when no TenantContext is set: direct tenant methods must do nothing.
        assertNull(TenantContext.get());
        assertEquals(0, costSnapshotBackfill.backfillMissingSnapshots());
        assertEquals(0, trackingService.pollBatch());
        assertEquals(0L, integrationKeyStartupCheck.countForCurrentTenant());
        assertEquals(0, costSnapshotBackfill.backfillForBusiness(null));
        assertEquals(0, shipmentPoller.pollForBusiness(null));
        assertEquals(0, costSnapshotBackfill.backfillForBusiness(bizC.business().getId()));
        assertEquals(0, shipmentPoller.pollForBusiness(bizC.business().getId()));
        assertNull(snapshotForOrderLine(bizA.business().getId(), seedA.orderLineId()));
        assertNull(snapshotForOrderLine(bizB.business().getId(), seedB.orderLineId()));
        assertNull(snapshotForOrderLine(bizC.business().getId(), seedC.orderLineId()));

        // 2. Running cost backfill for Business A updates A ONLY; B and suspended C stay untouched.
        int updatedA = costSnapshotBackfill.backfillForBusiness(bizA.business().getId());
        assertNull(TenantContext.get(), "TenantContext must be cleared after backfillForBusiness");
        assertTrue(updatedA >= 1);
        assertEquals(
                0,
                new BigDecimal("111.00")
                        .compareTo(
                                snapshotForOrderLine(
                                        bizA.business().getId(), seedA.orderLineId())));
        assertNull(
                snapshotForOrderLine(bizB.business().getId(), seedB.orderLineId()),
                "Job run for Business A must never touch Business B order lines");
        assertNull(
                snapshotForOrderLine(bizC.business().getId(), seedC.orderLineId()),
                "Suspended Business C must not be touched");

        // 3. Running runner across ACTIVE businesses updates B and skips suspended C cleanly.
        costSnapshotBackfill.run(new DefaultApplicationArguments());
        assertNull(TenantContext.get());
        assertEquals(
                0,
                new BigDecimal("222.00")
                        .compareTo(
                                snapshotForOrderLine(
                                        bizB.business().getId(), seedB.orderLineId())));
        assertNull(
                snapshotForOrderLine(bizC.business().getId(), seedC.orderLineId()),
                "Startup backfill runner must skip SUSPENDED Business C");

        // 4. Polling for Business A advances A's shipment ONLY; B and suspended C stay untouched.
        int polledA = shipmentPoller.pollForBusiness(bizA.business().getId());
        assertNull(TenantContext.get(), "TenantContext must be cleared after pollForBusiness");
        assertTrue(polledA >= 1);
        assertEquals(2, eventCountForShipment(bizA.business().getId(), seedA.shipmentId()));
        assertEquals(
                1,
                eventCountForShipment(bizB.business().getId(), seedB.shipmentId()),
                "Poller run for Business A must never poll Business B shipments");
        assertEquals(1, eventCountForShipment(bizC.business().getId(), seedC.shipmentId()));

        // 5. Scheduler run across ACTIVE businesses polls B, skips suspended C, and clears
        // TenantContext.
        shipmentPoller.scheduledPoll();
        assertNull(TenantContext.get(), "TenantContext must be cleared after scheduledPoll");
        assertEquals(2, eventCountForShipment(bizB.business().getId(), seedB.shipmentId()));
        assertEquals(
                1,
                eventCountForShipment(bizC.business().getId(), seedC.shipmentId()),
                "Scheduled poller must skip SUSPENDED Business C");

        // 6. IntegrationKeyStartupCheck iterates active businesses when verifying clients exist.
        TenantContext.runWith(
                bizB.business().getId(),
                () ->
                        integrationClientRepository.save(
                                new IntegrationClient(
                                        UUID.randomUUID(),
                                        "Job Check Client",
                                        "mk_job_" + suffix,
                                        secretCipher.encrypt("secret-" + suffix),
                                        true,
                                        bizB.owner().getId(),
                                        Instant.now(clock),
                                        null)));
        IntegrationKeyStartupCheck noKeyCheck =
                new IntegrationKeyStartupCheck(
                        integrationClientRepository,
                        new IntegrationProperties(),
                        businessRepository);
        assertThrows(
                IllegalStateException.class,
                () -> noKeyCheck.run(new DefaultApplicationArguments()));
        assertNull(
                TenantContext.get(),
                "TenantContext must be cleared even when startup check throws");
    }

    private TenantSeed seedBackfillAndShipmentFixture(
            ProvisionedBusiness tenant, String tag, BigDecimal cost) {
        UUID businessId = tenant.business().getId();
        UUID ownerId = tenant.owner().getId();
        Instant now = Instant.now(clock);
        return TenantContext.callWith(
                businessId,
                () -> {
                    Location wh =
                            locationRepository.saveAndFlush(
                                    new Location(
                                            UUID.randomUUID(),
                                            "WH-" + tag,
                                            "Warehouse " + tag,
                                            LocationType.WAREHOUSE,
                                            now));
                    UUID catId = UUID.randomUUID();
                    categoryRepository.save(new Category(catId, "Cat-" + tag, null, now));
                    UUID brandId = UUID.randomUUID();
                    brandRepository.save(new Brand(brandId, "Brand-" + tag, now));
                    UUID prodId = UUID.randomUUID();
                    productRepository.save(
                            new Product(
                                    prodId, "PRD-" + tag, "Product " + tag, catId, brandId, now));
                    UUID varId = UUID.randomUUID();
                    variantRepository.save(
                            new ProductVariant(
                                    varId,
                                    prodId,
                                    "SKU-" + tag,
                                    "Black",
                                    "M",
                                    null,
                                    new BigDecimal("500.00"),
                                    now));
                    variantCostRepository.save(
                            new VariantCostHistory(
                                    UUID.randomUUID(),
                                    varId,
                                    cost,
                                    Instant.parse("2020-01-01T00:00:00Z"),
                                    VariantCostHistory.SourceType.MANUAL,
                                    null,
                                    null,
                                    now));
                    jdbcTemplate.update(
                            """
                            INSERT INTO inventory_balances
                              (id, business_id, location_id, variant_id, on_hand, reserved, in_inspection)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 10, 1, 0)
                            """,
                            UUID.randomUUID(),
                            wh.getId(),
                            varId);

                    // Order 1: SHIPPED with NULL unit_cost_snapshot for OrderCostSnapshotBackfill
                    // test.
                    UUID backfillOrderId = UUID.randomUUID();
                    jdbcTemplate.update(
                            """
                            INSERT INTO orders
                              (id, business_id, order_number, channel, status, location_id, fulfillment_location_id,
                               customer_name, phone_raw, address, subtotal, discount_total, shipping_fee, total,
                               payment_mode, advance_amount, cod_amount, created_by, created_at)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, 'ONLINE', 'SHIPPED', ?, ?, 'Customer',
                                    '01711111111', 'Dhaka', 500.00, 0.00, 60.00, 560.00, 'COD', 0.00, 560.00, ?, ?)
                            """,
                            backfillOrderId,
                            "ORD-BF-" + tag,
                            wh.getId(),
                            wh.getId(),
                            ownerId,
                            Timestamp.from(now));
                    UUID orderLineId = UUID.randomUUID();
                    jdbcTemplate.update(
                            """
                            INSERT INTO order_lines
                              (id, business_id, order_id, line_index, variant_id, product_name_snapshot,
                               sku_snapshot, quantity, unit_price, line_total, unit_cost_snapshot)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, 0, ?, 'Product', ?, 1, 500.00, 500.00, NULL)
                            """,
                            orderLineId,
                            backfillOrderId,
                            varId,
                            "SKU-" + tag);

                    // Order 2: READY_TO_SHIP + active BOOKED shipment + MockCourierState for poller
                    // test.
                    UUID shipOrderId = UUID.randomUUID();
                    jdbcTemplate.update(
                            """
                            INSERT INTO orders
                              (id, business_id, order_number, channel, status, location_id, fulfillment_location_id,
                               customer_name, phone_raw, address, subtotal, discount_total, shipping_fee, total,
                               payment_mode, advance_amount, cod_amount, created_by, created_at)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, 'ONLINE', 'READY_TO_SHIP', ?, ?, 'Receiver',
                                    '01722222222', 'Dhaka', 500.00, 0.00, 60.00, 560.00, 'COD', 0.00, 560.00, ?, ?)
                            """,
                            shipOrderId,
                            "ORD-SHP-" + tag,
                            wh.getId(),
                            wh.getId(),
                            ownerId,
                            Timestamp.from(now));
                    jdbcTemplate.update(
                            """
                            INSERT INTO order_lines
                              (id, business_id, order_id, line_index, variant_id, product_name_snapshot,
                               sku_snapshot, quantity, unit_price, line_total, unit_cost_snapshot)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, 0, ?, 'Product', ?, 1, 500.00, 500.00, 200.00)
                            """,
                            UUID.randomUUID(),
                            shipOrderId,
                            varId,
                            "SKU-" + tag);

                    UUID shipmentId = UUID.randomUUID();
                    String consignmentId = "CN-JOB-" + tag;
                    jdbcTemplate.update(
                            """
                            INSERT INTO shipments
                              (id, business_id, shipment_number, order_id, courier, source, consignment_id,
                               merchant_ref, recipient_name, recipient_phone, recipient_address, cod_amount,
                               weight_kg, booked_by, booked_at)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'PATHAO', 'API', ?, ?,
                                    'Receiver', '01722222222', 'Dhaka', 560.00, 0.50, ?, ?)
                            """,
                            shipmentId,
                            "SHP-JOB-" + tag,
                            shipOrderId,
                            consignmentId,
                            "ORD-SHP-" + tag,
                            ownerId,
                            Timestamp.from(now));

                    jdbcTemplate.update(
                            """
                            INSERT INTO shipment_events
                              (id, business_id, shipment_id, status, raw_status, source, actor_id, occurred_at, recorded_at, needs_review)
                            VALUES (?, current_setting('app.business_id')::uuid, ?, 'BOOKED', 'Booked', 'BOOKING', ?, ?, ?, false)
                            """,
                            UUID.randomUUID(),
                            shipmentId,
                            ownerId,
                            Timestamp.from(now),
                            Timestamp.from(now));

                    mockCourierStateRepository.saveAndFlush(
                            new MockCourierState(
                                    UUID.randomUUID(),
                                    Courier.PATHAO,
                                    consignmentId,
                                    "Picked",
                                    null,
                                    null,
                                    now,
                                    "ORD-SHP-" + tag,
                                    consignmentId,
                                    "Receiver",
                                    "01722222222",
                                    "Dhaka",
                                    new BigDecimal("560.00"),
                                    now,
                                    null));

                    return new TenantSeed(orderLineId, shipmentId);
                });
    }

    private BigDecimal snapshotForOrderLine(UUID businessId, UUID orderLineId) {
        return TenantContext.callWith(
                businessId,
                () ->
                        jdbcTemplate.queryForObject(
                                "SELECT unit_cost_snapshot FROM order_lines WHERE id = ?",
                                BigDecimal.class,
                                orderLineId));
    }

    private int eventCountForShipment(UUID businessId, UUID shipmentId) {
        return TenantContext.callWith(
                businessId,
                () ->
                        shipmentEventRepository
                                .findByShipmentIdOrderByRecordedAtAsc(shipmentId)
                                .size());
    }

    private record TenantSeed(UUID orderLineId, UUID shipmentId) {}
}
