package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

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
import com.merqo.catalog.VariantPriceHistory;
import com.merqo.catalog.VariantPriceHistoryRepository;
import com.merqo.finance.domain.AllocationMethod;
import com.merqo.finance.persistence.AllocationRuleShareEntity;
import com.merqo.finance.persistence.AllocationRuleShareRepository;
import com.merqo.finance.persistence.AllocationRuleVersionEntity;
import com.merqo.finance.persistence.AllocationRuleVersionRepository;
import com.merqo.finance.persistence.CapitalEntryEntity;
import com.merqo.finance.persistence.CapitalEntryRepository;
import com.merqo.finance.persistence.CapitalEntryType;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.persistence.CostEntryVersionEntity;
import com.merqo.finance.persistence.CostEntryVersionRepository;
import com.merqo.finance.persistence.CostScheduleVersionEntity;
import com.merqo.finance.persistence.CostScheduleVersionRepository;
import com.merqo.inventory.StockBalance;
import com.merqo.inventory.StockBalanceRepository;
import com.merqo.location.LocationRepository;
import com.merqo.orders.Order;
import com.merqo.orders.OrderCostSnapshotBackfill;
import com.merqo.orders.OrderLine;
import com.merqo.orders.OrderLineRepository;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.OrderStatusHistory;
import com.merqo.orders.OrderStatusHistoryRepository;
import com.merqo.orders.domain.OrderChannel;
import com.merqo.orders.domain.OrderStatus;
import com.merqo.orders.domain.PaymentTerms.PaymentMode;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.domain.ShipmentStatus;
import com.merqo.shipping.persistence.Shipment;
import com.merqo.shipping.persistence.ShipmentEvent;
import com.merqo.shipping.persistence.ShipmentEventRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.shipping.service.ShipmentTrackingService;
import com.merqo.user.AppUserRepository;

/**
 * Integration tests for Slice A2: Flyway V17 schema & seeded categories, append-only database
 * triggers, live {@code SHIPPED} order line cost snapshot stamping, and idempotent historical
 * backfill.
 */
@SpringBootTest
@ActiveProfiles("test")
class OrderCostSnapshotAndSchemaIntegrationTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private CostCategoryRepository categoryRepository;
    @Autowired private CostEntryVersionRepository entryVersionRepository;
    @Autowired private CostScheduleVersionRepository scheduleVersionRepository;
    @Autowired private AllocationRuleVersionRepository ruleVersionRepository;
    @Autowired private AllocationRuleShareRepository ruleShareRepository;
    @Autowired private CapitalEntryRepository capitalEntryRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private CategoryRepository catalogCategoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantPriceHistoryRepository priceHistoryRepository;
    @Autowired private VariantCostHistoryRepository costHistoryRepository;
    @Autowired private StockBalanceRepository stockBalanceRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private OrderLineRepository orderLineRepository;
    @Autowired private OrderStatusHistoryRepository orderStatusHistoryRepository;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private ShipmentEventRepository shipmentEventRepository;
    @Autowired private ShipmentTrackingService trackingService;
    @Autowired private OrderCostSnapshotBackfill backfill;

    @Test
    @DisplayName("V17 seeds 10 cost categories and enforces append-only triggers on all 5 tables")
    void v17SeedCategoriesAndAppendOnlyTriggers() {
        List<CostCategoryEntity> seeded = categoryRepository.findAllByOrderBySortOrderAscLabelAsc();
        assertTrue(seeded.size() >= 10);
        Set<String> codes =
                seeded.stream().map(CostCategoryEntity::getCode).collect(Collectors.toSet());
        assertTrue(
                codes.containsAll(
                        List.of(
                                "RENT",
                                "MANAGER_PAY",
                                "STAFF_PAY",
                                "ELECTRICITY",
                                "INTERNET",
                                "WATER",
                                "PACKAGING",
                                "TRANSPORT",
                                "MARKETING",
                                "OTHER")));
        CostCategoryEntity rent = categoryRepository.findByCodeIgnoreCase("RENT").orElseThrow();
        UUID ownerId = userRepository.findByDemoKey("owner").orElseThrow().getId();
        UUID dmId = locationRepository.findByCodeIgnoreCase("DM").orElseThrow().getId();

        CostEntryVersionEntity entry =
                entryVersionRepository.saveAndFlush(
                        new CostEntryVersionEntity(
                                UUID.randomUUID(),
                                dmId,
                                rent.getId(),
                                null,
                                LocalDate.of(2029, 1, 1),
                                new BigDecimal("50000.00"),
                                "test entry",
                                ownerId,
                                Instant.parse("2029-01-10T00:00:00Z")));
        assertTrue(entry.getSeq() > 0);

        CostScheduleVersionEntity sched =
                scheduleVersionRepository.saveAndFlush(
                        new CostScheduleVersionEntity(
                                UUID.randomUUID(),
                                dmId,
                                rent.getId(),
                                null,
                                LocalDate.of(2029, 1, 1),
                                new BigDecimal("50000.00"),
                                "test schedule",
                                ownerId,
                                Instant.parse("2029-01-10T00:00:00Z")));
        assertTrue(sched.getSeq() > 0);

        AllocationRuleVersionEntity rule =
                ruleVersionRepository.saveAndFlush(
                        new AllocationRuleVersionEntity(
                                UUID.randomUUID(),
                                LocalDate.of(2029, 1, 1),
                                AllocationMethod.CUSTOM_PERCENT,
                                "rule",
                                ownerId,
                                Instant.parse("2029-01-10T00:00:00Z")));
        assertTrue(rule.getSeq() > 0);

        AllocationRuleShareEntity share =
                ruleShareRepository.saveAndFlush(
                        new AllocationRuleShareEntity(
                                UUID.randomUUID(), rule.getId(), dmId, new BigDecimal("100.00")));

        CapitalEntryEntity cap =
                capitalEntryRepository.saveAndFlush(
                        new CapitalEntryEntity(
                                UUID.randomUUID(),
                                CapitalEntryType.INVESTMENT,
                                new BigDecimal("100000.00"),
                                LocalDate.of(2029, 1, 10),
                                "seed cap",
                                ownerId,
                                Instant.parse("2029-01-10T00:00:00Z")));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE cost_entry_versions SET amount = 1 WHERE id = ?",
                                entry.getId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM cost_entry_versions WHERE id = ?", entry.getId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE cost_schedule_versions SET amount = 1 WHERE id = ?",
                                sched.getId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM cost_schedule_versions WHERE id = ?", sched.getId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE allocation_rule_versions SET note = 'x' WHERE id = ?",
                                rule.getId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM allocation_rule_versions WHERE id = ?", rule.getId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE allocation_rule_shares SET percent = 50 WHERE id = ?",
                                share.getId()));
        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "DELETE FROM allocation_rule_shares WHERE id = ?", share.getId()));

        assertThrows(
                DataAccessException.class,
                () ->
                        jdbcTemplate.update(
                                "UPDATE capital_entries SET amount = 1 WHERE id = ?", cap.getId()));
        assertThrows(
                DataAccessException.class,
                () -> jdbcTemplate.update("DELETE FROM capital_entries WHERE id = ?", cap.getId()));
    }

    @Test
    @DisplayName(
            "Backfill resolves historical cost as of ship date idempotently and live SHIPPED stamps current snapshot")
    void backfillIdempotentAndShippedTransitionStampsSnapshot() {
        UUID ownerId = userRepository.findByDemoKey("owner").orElseThrow().getId();
        UUID whId = locationRepository.findByCodeIgnoreCase("WH").orElseThrow().getId();

        String tag = UUID.randomUUID().toString().substring(0, 8);
        Instant createdAt = Instant.parse("2028-01-01T00:00:00Z");

        Category cat =
                catalogCategoryRepository.save(
                        new Category(UUID.randomUUID(), "Cat " + tag, null, createdAt));
        Brand brand = brandRepository.save(new Brand(UUID.randomUUID(), "Brand " + tag, createdAt));
        Product prod =
                productRepository.save(
                        new Product(
                                UUID.randomUUID(),
                                "P-" + tag,
                                "Prod " + tag,
                                cat.getId(),
                                brand.getId(),
                                createdAt));
        ProductVariant variant =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                prod.getId(),
                                "SKU-" + tag,
                                "Black",
                                "L",
                                null,
                                new BigDecimal("250.00"),
                                createdAt));
        priceHistoryRepository.save(
                new VariantPriceHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        new BigDecimal("250.00"),
                        createdAt,
                        VariantPriceHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        createdAt));

        // Cost timeline: 100 from 2028-01-01, then raised to 140 from 2028-06-01
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        new BigDecimal("100.00"),
                        createdAt,
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        createdAt));

        // Legacy delivered order shipped on 2028-03-10 (before 140 cost change) with null snapshot
        UUID legacyOrderId = UUID.randomUUID();
        Order legacyOrder =
                new Order(
                        legacyOrderId,
                        "ORD-LEG-" + tag,
                        OrderChannel.ONLINE,
                        OrderStatus.DELIVERED,
                        whId,
                        null,
                        "Legacy Customer",
                        "+8801700000111",
                        "+8801700000111",
                        "Dhaka",
                        "Dhaka",
                        null,
                        "ext-" + tag,
                        null,
                        null,
                        new BigDecimal("500.00"),
                        BigDecimal.ZERO,
                        new BigDecimal("60.00"),
                        new BigDecimal("560.00"),
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        new BigDecimal("560.00"),
                        null,
                        null,
                        false,
                        ownerId,
                        null,
                        Instant.parse("2028-03-09T10:00:00Z"));
        legacyOrder.setFulfillmentLocationId(whId);
        legacyOrder.setClosedAt(Instant.parse("2028-03-12T10:00:00Z"));
        orderRepository.save(legacyOrder);

        OrderLine legacyLine =
                orderLineRepository.save(
                        new OrderLine(
                                UUID.randomUUID(),
                                legacyOrderId,
                                0,
                                variant.getId(),
                                prod.getName(),
                                variant.getSku(),
                                null,
                                "Black",
                                "L",
                                2,
                                new BigDecimal("250.00"),
                                new BigDecimal("500.00"),
                                new BigDecimal("250.00")));
        orderStatusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        legacyOrderId,
                        OrderStatus.READY_TO_SHIP,
                        OrderStatus.SHIPPED,
                        ownerId,
                        "user:owner",
                        "SHIPMENT_PICKED_UP",
                        null,
                        Instant.parse("2028-03-10T10:00:00Z")));
        orderStatusHistoryRepository.save(
                new OrderStatusHistory(
                        UUID.randomUUID(),
                        legacyOrderId,
                        OrderStatus.SHIPPED,
                        OrderStatus.DELIVERED,
                        ownerId,
                        "user:owner",
                        "SHIPMENT_DELIVERED",
                        null,
                        Instant.parse("2028-03-12T10:00:00Z")));

        // Add newer cost 140 effective 2028-06-01 (after legacy ship date)
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        variant.getId(),
                        new BigDecimal("140.00"),
                        Instant.parse("2028-06-01T00:00:00Z"),
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        Instant.parse("2028-06-01T00:00:00Z")));

        int firstRun = backfill.backfillMissingSnapshots();
        assertTrue(firstRun >= 1);
        OrderLine backfilled = orderLineRepository.findById(legacyLine.getId()).orElseThrow();
        assertNotNull(backfilled.getUnitCostSnapshot());
        assertEquals(0, new BigDecimal("100.00").compareTo(backfilled.getUnitCostSnapshot()));

        // Running a second time must change nothing
        int secondRun = backfill.backfillMissingSnapshots();
        assertEquals(0, secondRun);

        // Live SHIPPED transition on a current variant stamps cost as of now (140) and ignores
        // subsequent cost edits
        Instant liveNow = Instant.now();
        ProductVariant liveVariant =
                variantRepository.save(
                        new ProductVariant(
                                UUID.randomUUID(),
                                prod.getId(),
                                "SKU-LIV-" + tag,
                                "Blue",
                                "M",
                                null,
                                new BigDecimal("250.00"),
                                liveNow.minusSeconds(300)));
        priceHistoryRepository.save(
                new VariantPriceHistory(
                        UUID.randomUUID(),
                        liveVariant.getId(),
                        new BigDecimal("250.00"),
                        liveNow.minusSeconds(300),
                        VariantPriceHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        liveNow.minusSeconds(300)));
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        liveVariant.getId(),
                        new BigDecimal("140.00"),
                        liveNow.minusSeconds(60),
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        liveNow.minusSeconds(60)));

        StockBalance balance =
                stockBalanceRepository
                        .findByLocationIdAndVariantId(whId, liveVariant.getId())
                        .orElseGet(
                                () ->
                                        new StockBalance(
                                                UUID.randomUUID(),
                                                whId,
                                                liveVariant.getId(),
                                                liveNow));
        balance.apply(10, 2, balance.getInInspection(), liveNow);
        stockBalanceRepository.save(balance);

        UUID liveOrderId = UUID.randomUUID();
        Order liveOrder =
                new Order(
                        liveOrderId,
                        "ORD-LIV-" + tag,
                        OrderChannel.ONLINE,
                        OrderStatus.READY_TO_SHIP,
                        whId,
                        null,
                        "Live Customer",
                        "+8801700000222",
                        "+8801700000222",
                        "Dhaka",
                        "Dhaka",
                        null,
                        "ext2-" + tag,
                        null,
                        null,
                        new BigDecimal("250.00"),
                        BigDecimal.ZERO,
                        new BigDecimal("60.00"),
                        new BigDecimal("310.00"),
                        PaymentMode.COD,
                        BigDecimal.ZERO,
                        new BigDecimal("310.00"),
                        null,
                        null,
                        false,
                        ownerId,
                        null,
                        liveNow);
        liveOrder.setFulfillmentLocationId(whId);
        orderRepository.save(liveOrder);
        OrderLine liveLine =
                orderLineRepository.save(
                        new OrderLine(
                                UUID.randomUUID(),
                                liveOrderId,
                                0,
                                liveVariant.getId(),
                                prod.getName(),
                                liveVariant.getSku(),
                                null,
                                "Blue",
                                "M",
                                1,
                                new BigDecimal("250.00"),
                                new BigDecimal("250.00"),
                                new BigDecimal("250.00")));
        Shipment shipment =
                shipmentRepository.save(
                        new Shipment(
                                UUID.randomUUID(),
                                "SHP-" + tag,
                                liveOrderId,
                                Courier.STEADFAST,
                                Shipment.Source.MANUAL,
                                "CON-" + tag,
                                "TRK-" + tag,
                                liveOrder.getOrderNumber(),
                                "Live Customer",
                                "+8801700000222",
                                "Dhaka",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                new BigDecimal("310.00"),
                                new BigDecimal("0.50"),
                                prod.getName(),
                                null,
                                ownerId,
                                liveNow,
                                null));
        shipmentEventRepository.save(
                new ShipmentEvent(
                        UUID.randomUUID(),
                        shipment.getId(),
                        ShipmentStatus.PICKUP_PENDING,
                        "PICKUP_PENDING",
                        ShipmentEvent.Source.BOOKING,
                        ownerId,
                        liveNow,
                        liveNow,
                        null,
                        null,
                        null,
                        null,
                        false,
                        null));

        trackingService.applyStatus(
                shipment.getId(),
                ShipmentStatus.IN_TRANSIT,
                "In Transit",
                ShipmentEvent.Source.MANUAL,
                ownerId,
                "owner",
                liveNow,
                null,
                null,
                "Picked up",
                null,
                null);

        OrderLine shippedLine = orderLineRepository.findById(liveLine.getId()).orElseThrow();
        assertNotNull(shippedLine.getUnitCostSnapshot());
        assertEquals(0, new BigDecimal("140.00").compareTo(shippedLine.getUnitCostSnapshot()));

        // Raise variant cost to 190 afterward; stamped snapshot must stay 140
        costHistoryRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        liveVariant.getId(),
                        new BigDecimal("190.00"),
                        Instant.now().plusSeconds(60),
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        ownerId,
                        Instant.now()));
        assertEquals(
                0,
                new BigDecimal("140.00")
                        .compareTo(
                                orderLineRepository
                                        .findById(liveLine.getId())
                                        .orElseThrow()
                                        .getUnitCostSnapshot()));
    }
}
