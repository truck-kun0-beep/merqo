package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.LocationAssignmentRepository;
import com.merqo.access.Permission;
import com.merqo.access.PermissionResolver.OverrideEffect;
import com.merqo.access.UserPermissionOverride;
import com.merqo.access.UserPermissionOverrideRepository;
import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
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
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.persistence.CostEntryVersionRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Integration tests for Slice D endpoints: branches, products, staff, stock, debts, investment,
 * orders-performance, CSV exports (formula guard + audit), and cost preview non-mutation parity.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ReportDrilldownAndExportIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private LocationRepository locationRepository;
    @Autowired private CostCategoryRepository costCategoryRepository;
    @Autowired private CostEntryVersionRepository costEntryRepository;
    @Autowired private CategoryRepository catalogCategoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository variantCostRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private com.merqo.tenancy.LoginDirectoryService loginDirectoryService;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName(
            "drilldowns: branches, products, staff, stock, orders-performance, investment (owner-only), and debts Phase 5/7 gating")
    void drilldownsAndPermissionGating() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Cookie managerCookie = signIn("manager-dm");
        Cookie cashierCookie = signIn("cashier");

        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        AppUser cashierUser = userRepository.findByDemoKey("cashier").orElseThrow();

        String uniq = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID varId =
                createVariant(
                        "D-SKU-" + uniq,
                        "=SUM(A1:A2) Promo Product", // tests formula injection guard too
                        new BigDecimal("60.00"),
                        new BigDecimal("150.00"));
        UUID sessionId = createClosedCashSession(dm.getId(), cashierUser.getId(), "CS-D-" + uniq);

        // Date window in clean 2025-07
        Instant july10 = Instant.parse("2025-07-10T10:00:00Z");
        UUID saleId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO sales (id, business_id, receipt_number, location_id, cash_session_id, cashier_id,
                    subtotal, promotion_discount, manual_discount, tax_total, total,
                    payment_method, idempotency_key, request_hash, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, ?, 300.00, 0.00, 20.00, 0.00, 280.00, 'CASH', ?, 'h', ?)
                """,
                saleId,
                "RCP-D-" + uniq,
                dm.getId(),
                sessionId,
                cashierUser.getId(),
                saleId.toString(),
                Timestamp.from(july10));
        jdbc.update(
                """
                INSERT INTO sale_lines (id, business_id, sale_id, line_index, variant_id, product_name_snapshot,
                    sku_snapshot, quantity, list_price, promotion_discount, manual_discount,
                    tax_amount, net_unit_price, line_subtotal, line_total, unit_cost_snapshot)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 0, ?, '=SUM(A1:A2) Promo Product', ?, 2, 150.00, 0.00, 20.00, 0.00, 140.00, 300.00, 280.00, 60.00)
                """,
                UUID.randomUUID(),
                saleId,
                varId,
                "D-SKU-" + uniq);

        // Order at WH (DELIVERED) & Cancelled order at DM
        UUID ordWh = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO orders (id, business_id, order_number, channel, status, location_id, customer_name,
                    phone_raw, address, subtotal, discount_total, shipping_fee, total,
                    payment_mode, advance_amount, cod_amount, created_by, created_at, confirmed_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'ONLINE', 'DELIVERED', ?, 'Cust', '01700000000', 'Dhaka',
                    150.00, 0.00, 60.00, 210.00, 'COD', 0, 210.00, ?, ?, ?)
                """,
                ordWh,
                "ORD-D-WH-" + uniq,
                wh.getId(),
                owner.getId(),
                Timestamp.from(july10),
                Timestamp.from(july10.plusSeconds(600)));
        jdbc.update(
                """
                INSERT INTO order_lines (id, business_id, order_id, line_index, variant_id, product_name_snapshot,
                    sku_snapshot, quantity, unit_price, line_total, unit_cost_snapshot)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 0, ?, '=SUM(A1:A2) Promo Product', ?, 1, 150.00, 150.00, 60.00)
                """,
                UUID.randomUUID(),
                ordWh,
                varId,
                "D-SKU-" + uniq);
        jdbc.update(
                """
                INSERT INTO order_status_history (id, business_id, order_id, from_status, to_status,
                    changed_by, actor_label, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'READY_TO_SHIP', 'SHIPPED', ?, 'Owner', ?)
                """,
                UUID.randomUUID(),
                ordWh,
                owner.getId(),
                Timestamp.from(july10.plusSeconds(1800)));

        // Stock balance for valuation check
        jdbc.update(
                """
                INSERT INTO inventory_balances (id, business_id, location_id, variant_id, on_hand, in_inspection)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 15, 2)
                ON CONFLICT (business_id, location_id, variant_id) DO NOTHING
                """,
                UUID.randomUUID(),
                dm.getId(),
                varId);

        // Supplier + ledger payable for /debts
        UUID supId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO suppliers (id, business_id, name, created_by) VALUES (?, current_setting('app.business_id')::uuid, ?, ?)
                """,
                supId,
                "Supplier Debt " + uniq,
                owner.getId());
        jdbc.update(
                """
                INSERT INTO supplier_ledger_entries (id, business_id, entry_number, supplier_id, entry_type,
                    amount, entry_date, created_by)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'PURCHASE', 2500.00, '2025-07-05', ?)
                """,
                UUID.randomUUID(),
                "SLE-D-" + uniq,
                supId,
                owner.getId());

        // 1. /reports/branches
        JsonNode branches =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/branches")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .param("sort", "NET_SALES")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(branches.get("branches").size() >= 2);
        assertTrue(branches.get("branches").get(0).has("operatingProfit"));

        // 2. /reports/products (filtering by search)
        JsonNode prods =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/products")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .param("q", "D-SKU-" + uniq)
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals(1, prods.get("products").size());
        JsonNode prodRow = prods.get("products").get(0);
        assertEquals(3L, prodRow.get("units").asLong());
        assertEquals(0, new BigDecimal("430.00").compareTo(prodRow.get("netSales").decimalValue()));
        assertEquals(0, new BigDecimal("180.00").compareTo(prodRow.get("cogs").decimalValue()));
        assertEquals(
                0, new BigDecimal("250.00").compareTo(prodRow.get("grossProfit").decimalValue()));

        // 3. /reports/staff (includes cashier activity, zero salary info)
        JsonNode staff =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/staff")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(staff.get("staff").size() >= 1);

        // 4. /reports/stock
        JsonNode stock =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/stock")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .param("locationId", dm.getId().toString())
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(stock.get("onHandUnits").asInt() >= 15);
        assertTrue(stock.has("stockValueAtCost"));

        // 5. /reports/orders-performance
        JsonNode perf =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/orders-performance")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(perf.get("delivered").asLong() >= 1L);

        // 6. /reports/investment (owner-only; manager & cashier 403)
        mockMvc.perform(get("/api/v1/reports/investment").cookie(managerCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/reports/investment").cookie(cashierCookie))
                .andExpect(status().isForbidden());
        JsonNode inv =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/investment")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(inv.has("netInvestedCapital"));
        assertTrue(
                inv.get("supplierPayables").decimalValue().compareTo(new BigDecimal("2500.00"))
                        >= 0);

        // 7. Sales-only viewer without COST_VIEW: verify omitted cost/profit keys + 403 on sort by
        // MARGIN
        Cookie salesOnlyCookie =
                createScopedUserAndLogin(
                        dm.getId(),
                        owner.getId(),
                        List.of(Permission.DASHBOARD_VIEW, Permission.FINANCE_REPORT_VIEW));
        JsonNode noCostBranches =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/branches")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .cookie(salesOnlyCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertFalse(noCostBranches.get("branches").get(0).has("grossProfit"));
        assertFalse(noCostBranches.get("branches").get(0).has("operatingProfit"));
        mockMvc.perform(
                        get("/api/v1/reports/branches")
                                .param("sort", "OPERATING_PROFIT")
                                .cookie(salesOnlyCookie))
                .andExpect(status().isForbidden());

        JsonNode noCostProds =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/products")
                                                .param("from", "2025-07-01")
                                                .param("to", "2025-07-31")
                                                .cookie(salesOnlyCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertFalse(noCostProds.get("products").get(0).has("cogs"));
        assertFalse(noCostProds.get("products").get(0).has("grossProfit"));
        assertFalse(noCostProds.get("products").get(0).has("marginPercent"));
        mockMvc.perform(
                        get("/api/v1/reports/products")
                                .param("sort", "MARGIN")
                                .cookie(salesOnlyCookie))
                .andExpect(status().isForbidden());

        JsonNode noCostStock =
                readJson(
                        mockMvc.perform(get("/api/v1/reports/stock").cookie(salesOnlyCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertFalse(noCostStock.has("stockValueAtCost"));
        assertFalse(noCostStock.has("inInspectionValue"));
        assertFalse(noCostStock.has("returnOnStockPercent"));

        // 8. /reports/debts section gating
        mockMvc.perform(get("/api/v1/reports/debts").cookie(cashierCookie))
                .andExpect(status().isForbidden());

        Cookie supplierOnly =
                createScopedUserAndLogin(
                        dm.getId(), owner.getId(), List.of(Permission.SUPPLIER_VIEW));
        JsonNode supDebts =
                readJson(
                        mockMvc.perform(get("/api/v1/reports/debts").cookie(supplierOnly))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(supDebts.has("supplierPayables"));
        assertFalse(supDebts.has("courierReceivables"));

        Cookie paymentOnly =
                createScopedUserAndLogin(
                        dm.getId(), owner.getId(), List.of(Permission.PAYMENT_VIEW));
        JsonNode payDebts =
                readJson(
                        mockMvc.perform(get("/api/v1/reports/debts").cookie(paymentOnly))
                                .andExpect(status().isOk())
                                .andReturn());
        assertFalse(payDebts.has("supplierPayables"));
        assertTrue(payDebts.has("courierReceivables"));

        // 9. CSV Exports: formula-injection guard, headers, audit log, and non-cost permissions
        MvcResult profitCsvRes =
                mockMvc.perform(
                                get("/api/v1/reports/profit.csv")
                                        .param("from", "2025-07-01")
                                        .param("to", "2025-07-31")
                                        .cookie(ownerCookie))
                        .andExpect(status().isOk())
                        .andExpect(
                                header().string(
                                                "Content-Type",
                                                org.hamcrest.Matchers.containsString("text/csv")))
                        .andReturn();
        String profitCsv = profitCsvRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(profitCsv.contains("Net Sales (ex-tax)"));
        assertTrue(profitCsv.contains("430.00"));

        // Sales-only user blocked from profit.csv, gets products.csv WITHOUT
        // COGS/GrossProfit/Margin columns
        mockMvc.perform(get("/api/v1/reports/profit.csv").cookie(salesOnlyCookie))
                .andExpect(status().isForbidden());

        String noCostProdCsv =
                mockMvc.perform(
                                get("/api/v1/reports/products.csv")
                                        .param("from", "2025-07-01")
                                        .param("to", "2025-07-31")
                                        .param("q", "D-SKU-" + uniq)
                                        .cookie(salesOnlyCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(noCostProdCsv.contains("COGS"));
        assertFalse(noCostProdCsv.contains("Gross Profit"));
        assertTrue(noCostProdCsv.contains("'=SUM(A1:A2) Promo Product"));

        List<AuditLog> exportAudits =
                auditLogRepository.findAll().stream()
                        .filter(a -> AuditAction.REPORT_EXPORTED.name().equals(a.getAction()))
                        .toList();
        assertTrue(exportAudits.size() >= 2);
    }

    @Test
    @DisplayName(
            "cost what-if preview: simulates profit impact without writing DB, and matches real PUT /costs/entries")
    void costPreviewNonMutatingAndParity() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        CostCategoryEntity elec =
                costCategoryRepository.findByCodeIgnoreCase("ELECTRICITY").orElseThrow();

        long entriesBefore = costEntryRepository.count();

        JsonNode preview =
                readJson(
                        mockMvc.perform(
                                        post("/api/v1/costs/preview")
                                                .cookie(ownerCookie)
                                                .with(CsrfTestSupport.csrf())
                                                .contentType(MediaType.APPLICATION_JSON)
                                                .content(
                                                        """
                                                        {"from":"2025-08-01","to":"2025-08-31","locationId":"%s","categoryId":"%s","month":"2025-08","amount":3500.00}
                                                        """
                                                                .formatted(
                                                                        dm.getId(), elec.getId())))
                                .andExpect(status().isOk())
                                .andReturn());

        // DB must not be modified by preview
        assertEquals(entriesBefore, costEntryRepository.count());
        assertEquals(
                0,
                new BigDecimal("3500.00")
                        .compareTo(preview.get("deltaOperatingExpenses").decimalValue()));
        assertEquals(
                0,
                new BigDecimal("-3500.00")
                        .compareTo(preview.get("deltaOperatingProfit").decimalValue()));

        // Apply same change for real and verify P&L matches preview.after identically
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"2025-08","amount":3500.00,"note":"Real bill"}
                                        """
                                                .formatted(dm.getId(), elec.getId())))
                .andExpect(status().isOk());

        JsonNode actualPnl =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2025-08-01")
                                                .param("to", "2025-08-31")
                                                .param("locationId", dm.getId().toString())
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());

        assertEquals(
                0,
                preview.get("after")
                        .get("operatingExpenses")
                        .decimalValue()
                        .compareTo(
                                actualPnl.get("current").get("operatingExpenses").decimalValue()));
        assertEquals(
                0,
                preview.get("after")
                        .get("operatingProfit")
                        .decimalValue()
                        .compareTo(actualPnl.get("current").get("operatingProfit").decimalValue()));
    }

    private Cookie createScopedUserAndLogin(
            UUID locationId, UUID ownerId, List<Permission> permissions) throws Exception {
        String uname = "scoped_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser u =
                new AppUser(
                        UUID.randomUUID(),
                        uname,
                        null,
                        "Scoped " + uname,
                        passwordEncoder.encode("Pass1234!"),
                        AccountType.STAFF,
                        Instant.now());
        u.setCreatedBy(ownerId);
        u.setMustChangePassword(false);
        u = userRepository.save(u);
        loginDirectoryService.register(u, u.getBusinessId(), Instant.now());
        assignmentRepository.save(
                new LocationAssignment(
                        UUID.randomUUID(),
                        u.getId(),
                        locationId,
                        AssignmentType.STAFF,
                        ownerId,
                        Instant.now()));
        for (Permission p : permissions) {
            overrideRepository.save(
                    new UserPermissionOverride(
                            UUID.randomUUID(),
                            u.getId(),
                            p.name(),
                            OverrideEffect.ALLOW,
                            p.isLocationScoped() ? locationId : null,
                            ownerId,
                            Instant.now()));
        }
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"identifier":"%s","password":"Pass1234!"}
                                                """
                                                        .formatted(uname)))
                        .andExpect(status().isOk())
                        .andReturn();
        return result.getResponse().getCookie(SESSION_COOKIE);
    }

    private UUID createVariant(String sku, String productName, BigDecimal cost, BigDecimal price) {
        String uniq = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        UUID catId = UUID.randomUUID();
        catalogCategoryRepository.save(new Category(catId, "Cat-" + uniq, null, Instant.now()));
        UUID brandId = UUID.randomUUID();
        brandRepository.save(new Brand(brandId, "Brand-" + uniq, Instant.now()));
        UUID prodId = UUID.randomUUID();
        productRepository.save(
                new Product(prodId, "P-" + uniq, productName, catId, brandId, Instant.now()));
        UUID varId = UUID.randomUUID();
        variantRepository.save(
                new ProductVariant(varId, prodId, sku, "Blue", "L", null, price, Instant.now()));
        variantCostRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        varId,
                        cost,
                        Instant.parse("2015-01-01T00:00:00Z"),
                        VariantCostHistory.SourceType.MANUAL,
                        null,
                        null,
                        Instant.now()));
        return varId;
    }

    private UUID createClosedCashSession(UUID locationId, UUID cashierId, String num) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO cash_sessions (id, business_id, session_number, location_id, cashier_id, opening_cash, opened_at, status, closed_at, closed_by)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, 0, now(), 'CLOSED', now(), ?)
                """,
                id,
                num,
                locationId,
                cashierId,
                cashierId);
        return id;
    }

    private JsonNode readJson(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Cookie signIn(String accountKey) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return result.getResponse().getCookie(SESSION_COOKIE);
    }
}
