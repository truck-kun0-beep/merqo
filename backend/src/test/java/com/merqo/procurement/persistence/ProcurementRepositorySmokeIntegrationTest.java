package com.merqo.procurement.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.merqo.catalog.Category;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.ProductVariant;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.procurement.domain.LedgerEntryType;
import com.merqo.procurement.domain.PurchaseOrderStatus;
import com.merqo.tenancy.NumberService;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

@SpringBootTest
@ActiveProfiles("test")
class ProcurementRepositorySmokeIntegrationTest {

    @Autowired private SupplierRepository supplierRepository;
    @Autowired private SupplierCategoryRepository supplierCategoryRepository;
    @Autowired private SupplierVariantRepository supplierVariantRepository;
    @Autowired private PurchaseOrderRepository purchaseOrderRepository;
    @Autowired private PurchaseOrderLineRepository purchaseOrderLineRepository;
    @Autowired private PurchaseOrderStatusHistoryRepository statusHistoryRepository;
    @Autowired private GoodsReceiptRepository goodsReceiptRepository;
    @Autowired private GoodsReceiptLineRepository goodsReceiptLineRepository;
    @Autowired private SupplierLedgerEntryRepository ledgerEntryRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private NumberService numberService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName(
            "persists V12 entities, sequences, and enforces append-only triggers on all 4 tables")
    void repositorySmokeAndAppendOnlyTriggers() {
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        AppUser owner = userRepository.findAll().stream().findFirst().orElseThrow();
        Location warehouse = locationRepository.findAll().stream().findFirst().orElseThrow();
        ProductVariant variant = variantRepository.findAll().stream().findFirst().orElseThrow();
        Category category = categoryRepository.findAll().stream().findFirst().orElseThrow();

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Supplier supplier =
                supplierRepository.save(
                        new Supplier(
                                UUID.randomUUID(),
                                "Smoke Supplier " + suffix,
                                "Smoke Textiles",
                                "Rahim",
                                "01700000000",
                                "01700000000",
                                "rahim@example.com",
                                "Dhaka",
                                "Notes",
                                30,
                                owner.getId(),
                                now));

        supplierCategoryRepository.save(new SupplierCategory(supplier.getId(), category.getId()));
        assertEquals(1, supplierCategoryRepository.findBySupplierId(supplier.getId()).size());

        SupplierVariant sv =
                supplierVariantRepository.save(
                        new SupplierVariant(
                                UUID.randomUUID(),
                                supplier.getId(),
                                variant.getId(),
                                "SUP-" + suffix,
                                new BigDecimal("250.00"),
                                7,
                                false,
                                now));
        assertTrue(
                supplierVariantRepository
                        .findBySupplierIdAndVariantId(supplier.getId(), variant.getId())
                        .isPresent());
        supplierVariantRepository.deleteById(sv.getId());

        long poSeq = numberService.next(NumberService.PO_NUMBER);
        assertTrue(poSeq >= 1);
        PurchaseOrder po =
                purchaseOrderRepository.save(
                        new PurchaseOrder(
                                UUID.randomUUID(),
                                "PO-SMK-" + suffix,
                                supplier.getId(),
                                warehouse.getId(),
                                "Smoke PO",
                                LocalDate.of(2026, 11, 25),
                                PurchaseOrder.Source.MANUAL,
                                owner.getId(),
                                now));

        PurchaseOrderLine line =
                purchaseOrderLineRepository.save(
                        new PurchaseOrderLine(
                                UUID.randomUUID(),
                                po.getId(),
                                variant.getId(),
                                "Smoke Product",
                                variant.getSku(),
                                null,
                                variant.getColor(),
                                variant.getSize(),
                                10,
                                new BigDecimal("250.00"),
                                0));

        PurchaseOrderStatusHistory hist =
                statusHistoryRepository.save(
                        new PurchaseOrderStatusHistory(
                                UUID.randomUUID(),
                                po.getId(),
                                null,
                                PurchaseOrderStatus.DRAFT,
                                owner.getId(),
                                null,
                                "Created",
                                now));

        long grnSeq = numberService.next(NumberService.GOODS_RECEIPT_NUMBER);
        assertTrue(grnSeq >= 1);
        GoodsReceipt receipt =
                goodsReceiptRepository.save(
                        new GoodsReceipt(
                                UUID.randomUUID(),
                                "GRN-SMK-" + suffix,
                                po.getId(),
                                supplier.getId(),
                                warehouse.getId(),
                                "CH-" + suffix,
                                "Smoke receipt",
                                owner.getId(),
                                now,
                                "idem-" + suffix,
                                "hash-" + suffix,
                                new BigDecimal("1250.00")));

        GoodsReceiptLine grnLine =
                goodsReceiptLineRepository.save(
                        new GoodsReceiptLine(
                                UUID.randomUUID(),
                                receipt.getId(),
                                line.getId(),
                                variant.getId(),
                                "Smoke Product",
                                variant.getSku(),
                                null,
                                variant.getColor(),
                                variant.getSize(),
                                5,
                                new BigDecimal("250.00"),
                                new BigDecimal("250.00"),
                                null,
                                null));
        assertEquals(5, goodsReceiptLineRepository.sumReceivedForPoLine(line.getId()));

        long ledSeq = numberService.next(NumberService.SUPPLIER_LEDGER_NUMBER);
        assertTrue(ledSeq >= 1);
        SupplierLedgerEntry ledgerEntry =
                ledgerEntryRepository.save(
                        new SupplierLedgerEntry(
                                UUID.randomUUID(),
                                "LED-SMK-" + suffix,
                                supplier.getId(),
                                LedgerEntryType.PURCHASE,
                                new BigDecimal("1250.00"),
                                LocalDate.of(2026, 11, 20),
                                po.getId(),
                                receipt.getId(),
                                null,
                                null,
                                "Purchase receipt",
                                null,
                                null,
                                owner.getId(),
                                now));

        // Verify append-only DB triggers on all 4 tables
        assertAppendOnly("purchase_order_status_history", "reason", hist.getId());
        assertAppendOnly("goods_receipts", "note", receipt.getId());
        assertAppendOnly("goods_receipt_lines", "quantity", grnLine.getId(), 99);
        assertAppendOnly("supplier_ledger_entries", "note", ledgerEntry.getId());
    }

    @Test
    @DisplayName("append-only repositories declare no update or delete methods")
    void appendOnlyRepositoriesHaveNoMutationMethods() {
        List<Class<?>> repos =
                List.of(
                        PurchaseOrderStatusHistoryRepository.class,
                        GoodsReceiptRepository.class,
                        GoodsReceiptLineRepository.class,
                        SupplierLedgerEntryRepository.class);
        List<String> forbidden = new ArrayList<>();
        for (Class<?> repo : repos) {
            for (java.lang.reflect.Method method : repo.getDeclaredMethods()) {
                String name = method.getName().toLowerCase(java.util.Locale.ROOT);
                if (name.startsWith("delete")
                        || name.startsWith("remove")
                        || name.startsWith("update")) {
                    forbidden.add(repo.getSimpleName() + "." + method.getName());
                }
            }
        }
        assertEquals(List.of(), forbidden);
    }

    private void assertAppendOnly(String table, String column, UUID id) {
        assertAppendOnly(table, column, id, "TAMPERED");
    }

    private void assertAppendOnly(String table, String column, UUID id, Object value) {
        DataAccessException updateErr =
                assertThrows(
                        DataAccessException.class,
                        () ->
                                jdbcTemplate.update(
                                        "update " + table + " set " + column + " = ? where id = ?",
                                        value,
                                        id));
        assertTrue(updateErr.getMessage().contains("append only"), updateErr.getMessage());

        DataAccessException deleteErr =
                assertThrows(
                        DataAccessException.class,
                        () -> jdbcTemplate.update("delete from " + table + " where id = ?", id));
        assertTrue(deleteErr.getMessage().contains("append only"), deleteErr.getMessage());
    }
}
