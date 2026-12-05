package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Integration tests for Slice C: aggregated SQL fact queries, known-answer worked scenario,
 * fixed-seed 60-sale/20-order oracle check, Asia/Dhaka midnight boundary (17:59:59Z vs 18:00:00Z),
 * whole-body Jackson privacy assertions, and constant-count SQL statement verification.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ReportEngineIntegrationTest.QueryCountingConfig.class)
class ReportEngineIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private LocationRepository locationRepository;
    @Autowired private CostCategoryRepository costCategoryRepository;
    @Autowired private CategoryRepository catalogCategoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository variantCostRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    /** Counts executed SQL statements on the current thread to prove O(1) statement count. */
    static final class SqlCounter {
        private static final ThreadLocal<AtomicInteger> COUNT =
                ThreadLocal.withInitial(AtomicInteger::new);

        static void reset() {
            COUNT.get().set(0);
        }

        static int get() {
            return COUNT.get().get();
        }

        static void increment() {
            COUNT.get().incrementAndGet();
        }
    }

    @TestConfiguration
    static class QueryCountingConfig {
        @Bean
        BeanPostProcessor dataSourceCountingPostProcessor() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName)
                        throws BeansException {
                    if (bean instanceof DataSource ds) {
                        return Proxy.newProxyInstance(
                                ds.getClass().getClassLoader(),
                                new Class<?>[] {DataSource.class},
                                (proxy, method, args) -> {
                                    Object ret = method.invoke(ds, args);
                                    if ("getConnection".equals(method.getName())
                                            && ret instanceof Connection conn) {
                                        return wrapConnection(conn);
                                    }
                                    return ret;
                                });
                    }
                    return bean;
                }
            };
        }

        private static Connection wrapConnection(Connection conn) {
            return (Connection)
                    Proxy.newProxyInstance(
                            conn.getClass().getClassLoader(),
                            new Class<?>[] {Connection.class},
                            (proxy, method, args) -> {
                                Object ret = method.invoke(conn, args);
                                if (("prepareStatement".equals(method.getName())
                                                || "createStatement".equals(method.getName()))
                                        && ret instanceof Statement st) {
                                    return wrapStatement(st);
                                }
                                return ret;
                            });
        }

        private static Statement wrapStatement(Statement st) {
            Class<?>[] ifaces =
                    st instanceof PreparedStatement
                            ? new Class<?>[] {PreparedStatement.class}
                            : new Class<?>[] {Statement.class};
            return (Statement)
                    Proxy.newProxyInstance(
                            st.getClass().getClassLoader(),
                            ifaces,
                            (proxy, method, args) -> {
                                if (method.getName().startsWith("execute")) {
                                    SqlCounter.increment();
                                }
                                try {
                                    return method.invoke(st, args);
                                } catch (java.lang.reflect.InvocationTargetException ite) {
                                    throw ite.getCause();
                                }
                            });
        }
    }

    @Test
    @DisplayName(
            "known-answer worked scenario (2032-03): POS promo/manual/return/inspection write-off, online full/partial/refused, fees, adjustments, 3-month costs & allocation")
    void workedScenarioExactProfitAndOverview() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        UUID variantId = createVariantWithCost("SLICE-C-WORKED", new BigDecimal("100.00"));
        UUID sessionId = createClosedCashSession(dm.getId(), owner.getId(), "CS-C-2032");

        // --- March 2024 (2024-03-01 .. 2024-03-31, clean period before demo/2031) ---
        Instant march10 = Instant.parse("2024-03-10T10:00:00Z"); // 16:00 Dhaka
        Instant march12 = Instant.parse("2024-03-12T10:00:00Z");

        // 1. POS Sale at DM: 3 units @ 200 = 600, promo 50, manual 50 -> net 500, COGS 300
        UUID saleId = UUID.randomUUID();
        UUID saleLineId = UUID.randomUUID();
        insertSale(
                saleId,
                "RCP-C-2032-1",
                dm.getId(),
                sessionId,
                owner.getId(),
                bd("600.00"),
                bd("50.00"),
                bd("50.00"),
                bd("0.00"),
                bd("500.00"),
                march10);
        insertSaleLine(
                saleLineId,
                saleId,
                0,
                variantId,
                3,
                bd("200.00"),
                bd("50.00"),
                bd("50.00"),
                bd("0.00"),
                bd("500.00"),
                bd("100.00"));

        // 2. POS Return at DM: 1 unit refunded 160 -> INSPECTION, then INSPECTION_WRITE_OFF (-1 @
        // cost 100)
        UUID retId = UUID.randomUUID();
        insertSaleReturn(
                retId,
                "RET-C-2032-1",
                saleId,
                dm.getId(),
                sessionId,
                owner.getId(),
                bd("160.00"),
                march10.plusSeconds(3600));
        insertSaleReturnLine(
                UUID.randomUUID(), retId, saleLineId, variantId, 1, bd("160.00"), "INSPECTION");
        insertStockMovement(
                dm.getId(),
                variantId,
                "INSPECTION_WRITE_OFF",
                -1,
                bd("100.00"),
                owner.getId(),
                march10.plusSeconds(7200));

        // 3. Adjustment loss at DM (-1 @ 100)
        insertStockMovement(
                dm.getId(), variantId, "ADJUSTMENT_OUT", -1, bd("100.00"), owner.getId(), march12);

        // 4. Online Order #1 at WH (DELIVERED): 2 units @ 200 = 400, order discount 40, shipping 60
        // -> net 360, delivery 60, COGS 200
        UUID ord1 =
                insertOrder(
                        "ORD-C-2032-1",
                        wh.getId(),
                        null,
                        "DELIVERED",
                        bd("400.00"),
                        bd("40.00"),
                        bd("60.00"),
                        bd("420.00"),
                        owner.getId(),
                        march12);
        insertOrderLine(ord1, 0, variantId, 2, bd("200.00"), bd("400.00"), bd("100.00"));
        insertOrderStatus(ord1, "READY_TO_SHIP", "SHIPPED", owner.getId(), march12);
        insertOrderStatus(ord1, "SHIPPED", "DELIVERED", owner.getId(), march12.plusSeconds(86400));

        // Verified advance payment on Order #1 (120.00 on 2024-03-11; order is ADVANCE_COD with
        // 300 COD)
        jdbc.update(
                "UPDATE orders SET payment_mode = 'ADVANCE_COD', advance_amount = 120.00, cod_amount = 300.00 WHERE id = ?",
                ord1);
        UUID pay1 =
                insertOrderPayment(
                        ord1,
                        "PAY-C-2024-1",
                        bd("120.00"),
                        owner.getId(),
                        Instant.parse("2024-03-11T09:00:00Z"));
        insertPaymentDecision(
                pay1, "VERIFIED", owner.getId(), Instant.parse("2024-03-11T10:00:00Z"));

        // 5. Online Order #2 fulfilled at DM branch (DELIVERED with partial return of 1 of 2 units)
        // -> net 200, delivery 50, COGS 100
        UUID ord2 =
                insertOrder(
                        "ORD-C-2032-2",
                        dm.getId(),
                        dm.getId(),
                        "DELIVERED",
                        bd("400.00"),
                        bd("0.00"),
                        bd("50.00"),
                        bd("450.00"),
                        owner.getId(),
                        march12);
        UUID ord2Line =
                insertOrderLine(ord2, 0, variantId, 2, bd("200.00"), bd("400.00"), bd("100.00"));
        insertOrderStatus(ord2, "READY_TO_SHIP", "SHIPPED", owner.getId(), march12);
        UUID ship2 = insertShipment(ord2, "SHP-C-2032-2", "CON-C-2", owner.getId(), march12);
        insertPartialReturn(ship2, ord2Line, 1, owner.getId(), march12.plusSeconds(7200));

        // 6. Online Order #3 at WH (SHIPPED then REFUSED) -> contributes 0 sales/delivery/COGS,
        // only courier fee 30
        UUID ord3 =
                insertOrder(
                        "ORD-C-2032-3",
                        wh.getId(),
                        null,
                        "REFUSED",
                        bd("400.00"),
                        bd("0.00"),
                        bd("60.00"),
                        bd("460.00"),
                        owner.getId(),
                        march12);
        insertOrderLine(ord3, 0, variantId, 2, bd("200.00"), bd("400.00"), bd("100.00"));
        insertOrderStatus(ord3, "READY_TO_SHIP", "SHIPPED", owner.getId(), march12);
        insertOrderStatus(ord3, "SHIPPED", "REFUSED", owner.getId(), march12.plusSeconds(86400));

        // 7. Pending/Unshipped Order #4 in March -> MUST NOT count!
        UUID ord4 =
                insertOrder(
                        "ORD-C-2032-4",
                        wh.getId(),
                        null,
                        "CONFIRMED",
                        bd("800.00"),
                        bd("0.00"),
                        bd("60.00"),
                        bd("860.00"),
                        owner.getId(),
                        march12);
        insertOrderLine(ord4, 0, variantId, 4, bd("200.00"), bd("800.00"), bd("100.00"));

        // Record COD collections before settling Ord1 (300) and Ord3 (30) so PaymentHardening
        // invariants hold
        jdbc.update(
                "INSERT INTO cod_collections (id, order_id, courier, amount, collected_on, recorded_by) VALUES (?, ?, 'PATHAO', 300.00, ?, ?)",
                UUID.randomUUID(),
                ord1,
                java.sql.Date.valueOf(LocalDate.of(2024, 3, 14)),
                owner.getId());
        jdbc.update(
                "INSERT INTO cod_collections (id, order_id, courier, amount, collected_on, recorded_by) VALUES (?, ?, 'PATHAO', 30.00, ?, ?)",
                UUID.randomUUID(),
                ord3,
                java.sql.Date.valueOf(LocalDate.of(2024, 3, 14)),
                owner.getId());

        // Courier settlement on 2024-03-15: Ord1 (cod 300, fee 25, net 275) + Ord3 (cod 30, fee 30,
        // net 0)? fee total = 55, net total = 275
        UUID settlementId =
                insertSettlement(
                        "STL-C-2024-1",
                        "REF-C-2024-1",
                        LocalDate.of(2024, 3, 15),
                        bd("275.00"),
                        bd("55.00"),
                        owner.getId());
        insertSettlementLine(settlementId, ord1, bd("300.00"), bd("25.00"), bd("275.00"));
        insertSettlementLine(settlementId, ord3, bd("30.00"), bd("30.00"), bd("0.00"));

        // 8. Operating costs: schedule from 2024-01 (DM rent = 10000), updated 2024-03 (DM rent =
        // 12000), unconfirmed at DM! + Central marketing 4000.00 confirmed
        CostCategoryEntity rent = costCategoryRepository.findByCodeIgnoreCase("RENT").orElseThrow();
        CostCategoryEntity mktg =
                costCategoryRepository.findByCodeIgnoreCase("MARKETING").orElseThrow();
        setCostSchedule(ownerCookie, dm.getId(), rent.getId(), "2024-01", "10000.00", "Q1 rent");
        setCostSchedule(
                ownerCookie, dm.getId(), rent.getId(), "2024-03", "12000.00", "March increase");
        setCostEntry(ownerCookie, null, mktg.getId(), "2024-03", "4000.00", "March ads");

        // Allocation rule: EQUAL starting 2024-01
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2024-01","method":"EQUAL","note":"2024 equal"}
                                        """))
                .andExpect(status().isCreated());

        // Expected Company totals for 2024-03-01..2024-03-31:
        // NetSales = (500 - 160) + 360 + 200 + 0 = 900.00
        // DeliveryIncome = 60 + 50 = 110.00
        // COGS = (300 - 100) + 200 + 100 + 0 = 500.00
        // GrossProfit = (900 + 110) - 500 = 510.00
        // Shrinkage = 100 + 100 = 200.00
        // CourierFees = 25 + 30 = 55.00
        // DirectCosts = 12000.00 (schedule unconfirmed!)
        // AllocatedCentral = 4000.00
        // OperatingExpenses = 200 + 55 + 12000 + 4000 = 16255.00
        // OperatingProfit = 510 - 16255 = -15745.00
        // CashReceived = 500 (posPay) + 120 (verifiedOnline) + 275 (settlement) - 160 (posRefund) =
        // 735.00
        JsonNode pnl =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2024-03-01")
                                                .param("to", "2024-03-31")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());

        JsonNode cur = pnl.get("current");
        assertMoneyEq("900.00", cur.get("netSales"));
        assertMoneyEq("110.00", cur.get("deliveryIncome"));
        assertMoneyEq("500.00", cur.get("cogs"));
        assertMoneyEq("400.00", cur.get("grossProfit"));
        assertMoneyEq("200.00", cur.get("shrinkage"));
        assertMoneyEq("55.00", cur.get("courierFees"));
        assertMoneyEq("12000.00", cur.get("directCostsTotal"));
        assertMoneyEq("4000.00", cur.get("allocatedCentralCosts"));
        assertMoneyEq("16255.00", cur.get("operatingExpenses"));
        assertMoneyEq("-15745.00", cur.get("operatingProfit"));
        assertMoneyEq("735.00", cur.get("cashMovements").get("netCashReceived"));
        assertTrue(pnl.get("unconfirmedCostsPresent").asBoolean());

        // Check Overview KPIs & Trend reconciliation on same range
        JsonNode overview =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/overview")
                                                .param("from", "2024-03-01")
                                                .param("to", "2024-03-31")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertMoneyEq("900.00", overview.get("kpis").get("netSales").get("current"));
        assertMoneyEq("-15745.00", overview.get("kpis").get("operatingProfit").get("current"));

        BigDecimal trendSalesSum = BigDecimal.ZERO;
        BigDecimal trendOpProfitSum = BigDecimal.ZERO;
        for (JsonNode pt : overview.get("trend")) {
            trendSalesSum = trendSalesSum.add(pt.get("netSales").decimalValue());
            trendOpProfitSum = trendOpProfitSum.add(pt.get("operatingProfit").decimalValue());
        }
        assertEquals(0, new BigDecimal("900.00").compareTo(trendSalesSum));
        assertEquals(0, new BigDecimal("-15745.00").compareTo(trendOpProfitSum));

        // Partial-month proration check: 2024-01-01..2024-01-15 -> 15/31 of 10000.00 = 4838.71
        JsonNode janHalf =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2024-01-01")
                                                .param("to", "2024-01-15")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertMoneyEq("4838.71", janHalf.get("current").get("directCostsTotal"));
    }

    @Test
    @DisplayName("Dhaka midnight boundary: 17:59:59Z stays on day D; 18:00:00Z falls on day D+1")
    void dhakaMidnightBoundaryTest() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        UUID variantId = createVariantWithCost("SLICE-C-TZ", new BigDecimal("40.00"));
        UUID sessionId = createClosedCashSession(dm.getId(), owner.getId(), "CS-C-2033");

        Instant beforeMidnightDhaka =
                Instant.parse("2016-05-10T17:59:59Z"); // 2016-05-10 23:59:59 +06:00
        Instant atMidnightDhaka =
                Instant.parse("2016-05-10T18:00:00Z"); // 2016-05-11 00:00:00 +06:00

        UUID s1 = UUID.randomUUID();
        insertSale(
                s1,
                "RCP-TZ-1",
                dm.getId(),
                sessionId,
                owner.getId(),
                bd("111.00"),
                bd("0.00"),
                bd("0.00"),
                bd("0.00"),
                bd("111.00"),
                beforeMidnightDhaka);
        insertSaleLine(
                UUID.randomUUID(),
                s1,
                0,
                variantId,
                1,
                bd("111.00"),
                bd("0.00"),
                bd("0.00"),
                bd("0.00"),
                bd("111.00"),
                bd("40.00"));

        UUID s2 = UUID.randomUUID();
        insertSale(
                s2,
                "RCP-TZ-2",
                dm.getId(),
                sessionId,
                owner.getId(),
                bd("222.00"),
                bd("0.00"),
                bd("0.00"),
                bd("0.00"),
                bd("222.00"),
                atMidnightDhaka);
        insertSaleLine(
                UUID.randomUUID(),
                s2,
                0,
                variantId,
                1,
                bd("222.00"),
                bd("0.00"),
                bd("0.00"),
                bd("0.00"),
                bd("222.00"),
                bd("40.00"));

        JsonNode day1 =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2016-05-10")
                                                .param("to", "2016-05-10")
                                                .param("locationId", dm.getId().toString())
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertMoneyEq("111.00", day1.get("current").get("netSales"));

        JsonNode day2 =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2016-05-11")
                                                .param("to", "2016-05-11")
                                                .param("locationId", dm.getId().toString())
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertMoneyEq("222.00", day2.get("current").get("netSales"));
    }

    @Test
    @DisplayName(
            "privacy & definitions: user without COST_VIEW gets overview & P&L with all cost/profit JSON keys absent; manager 404 out-of-scope; cashier 403 on reports & 200 on definitions")
    void privacyKeyAbsenceAndAccessControl() throws Exception {
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        // Create dedicated sales-viewer without COST_VIEW at DM
        String uname = "salesonly_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser salesViewer =
                new AppUser(
                        UUID.randomUUID(),
                        uname,
                        null,
                        "Sales Viewer No Cost",
                        passwordEncoder.encode("Pass1234!"),
                        AccountType.STAFF,
                        Instant.now());
        salesViewer.setCreatedBy(owner.getId());
        salesViewer.setMustChangePassword(false);
        userRepository.save(salesViewer);
        assignmentRepository.save(
                new LocationAssignment(
                        UUID.randomUUID(),
                        salesViewer.getId(),
                        dm.getId(),
                        AssignmentType.STAFF,
                        owner.getId(),
                        Instant.now()));
        overrideRepository.save(
                new UserPermissionOverride(
                        UUID.randomUUID(),
                        salesViewer.getId(),
                        Permission.DASHBOARD_VIEW.name(),
                        OverrideEffect.ALLOW,
                        dm.getId(),
                        owner.getId(),
                        Instant.now()));
        overrideRepository.save(
                new UserPermissionOverride(
                        UUID.randomUUID(),
                        salesViewer.getId(),
                        Permission.FINANCE_REPORT_VIEW.name(),
                        OverrideEffect.ALLOW,
                        dm.getId(),
                        owner.getId(),
                        Instant.now()));

        Cookie salesCookie = loginWithPassword(uname, "Pass1234!");

        JsonNode ov =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/overview")
                                                .param("from", "2016-05-10")
                                                .param("to", "2016-05-11")
                                                .cookie(salesCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(ov.get("kpis").has("netSales"));
        assertFalse(ov.has("profitSummary"));
        assertFalse(ov.has("unconfirmedCostsPresent"));
        assertFalse(ov.get("kpis").has("cogs"));
        assertFalse(ov.get("kpis").has("grossProfit"));
        assertFalse(ov.get("kpis").has("grossMarginPercent"));
        assertFalse(ov.get("kpis").has("operatingProfit"));
        assertFalse(ov.get("kpis").has("operatingMarginPercent"));
        assertFalse(ov.get("kpis").has("operatingExpenses"));
        for (JsonNode pt : ov.get("trend")) {
            assertTrue(pt.has("netSales"));
            assertFalse(pt.has("cogs"));
            assertFalse(pt.has("grossProfit"));
            assertFalse(pt.has("operatingProfit"));
        }

        JsonNode pnl =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2016-05-10")
                                                .param("to", "2016-05-11")
                                                .cookie(salesCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertFalse(pnl.has("costLines"));
        assertFalse(pnl.has("grossProfitComparison"));
        assertFalse(pnl.has("operatingProfitComparison"));
        assertFalse(pnl.has("operatingExpensesComparison"));
        JsonNode pnlCur = pnl.get("current");
        assertTrue(pnlCur.has("netSales"));
        assertFalse(pnlCur.has("cogs"));
        assertFalse(pnlCur.has("grossProfit"));
        assertFalse(pnlCur.has("shrinkage"));
        assertFalse(pnlCur.has("courierFees"));
        assertFalse(pnlCur.has("directCostsTotal"));
        assertFalse(pnlCur.has("allocatedCentralCosts"));
        assertFalse(pnlCur.has("operatingExpenses"));
        assertFalse(pnlCur.has("operatingProfit"));

        // Out-of-scope location -> 404
        Cookie managerCookie = signIn("manager-dm");
        mockMvc.perform(
                        get("/api/v1/reports/overview")
                                .param("locationId", ut.getId().toString())
                                .cookie(managerCookie))
                .andExpect(status().isNotFound());

        // Cashier blocked from reports (403) but allowed definitions (200); anonymous -> 401
        Cookie cashierCookie = signIn("cashier");
        mockMvc.perform(get("/api/v1/reports/overview").cookie(cashierCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/reports/profit-loss").cookie(cashierCookie))
                .andExpect(status().isForbidden());
        MvcResult defs =
                mockMvc.perform(get("/api/v1/reports/definitions").cookie(cashierCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        assertTrue(readJson(defs).size() >= 10);
        mockMvc.perform(get("/api/v1/reports/definitions"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.UNAUTHENTICATED));
    }

    @Test
    @DisplayName(
            "fixed-seed oracle (60 POS sales + 20 online orders in 2034-06) matches independent Java sum and uses constant O(1) SQL statements")
    void fixedSeedOracleAndSqlStatementCount() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        UUID variantId = createVariantWithCost("SLICE-C-ORACLE", new BigDecimal("75.00"));
        UUID sessionId = createClosedCashSession(dm.getId(), owner.getId(), "CS-C-2034");

        Random rng = new Random(842026L);
        BigDecimal expectedNetSales = BigDecimal.ZERO;
        BigDecimal expectedDelivery = BigDecimal.ZERO;
        BigDecimal expectedCogs = BigDecimal.ZERO;

        for (int i = 0; i < 60; i++) {
            int day = 1 + (i % 28);
            int qty = 1 + rng.nextInt(4);
            BigDecimal unitPrice = bd("150.00");
            BigDecimal gross = unitPrice.multiply(BigDecimal.valueOf(qty));
            BigDecimal discount =
                    BigDecimal.valueOf(rng.nextInt(3) * 10L).setScale(2, RoundingMode.HALF_UP);
            BigDecimal net = gross.subtract(discount);
            Instant ts =
                    LocalDate.of(2015, 6, day).atTime(12, 0).toInstant(java.time.ZoneOffset.UTC);

            UUID sid = UUID.randomUUID();
            insertSale(
                    sid,
                    "RCP-ORC-" + i,
                    dm.getId(),
                    sessionId,
                    owner.getId(),
                    gross,
                    discount,
                    bd("0.00"),
                    bd("0.00"),
                    net,
                    ts);
            insertSaleLine(
                    UUID.randomUUID(),
                    sid,
                    0,
                    variantId,
                    qty,
                    unitPrice,
                    discount,
                    bd("0.00"),
                    bd("0.00"),
                    net,
                    bd("75.00"));

            expectedNetSales = expectedNetSales.add(net);
            expectedCogs = expectedCogs.add(bd("75.00").multiply(BigDecimal.valueOf(qty)));
        }

        for (int i = 0; i < 20; i++) {
            int day = 1 + (i % 28);
            int qty = 1 + rng.nextInt(3);
            boolean refused = (i % 5 == 0);
            BigDecimal sub = bd("200.00").multiply(BigDecimal.valueOf(qty));
            BigDecimal shipFee = bd("60.00");
            Instant ts =
                    LocalDate.of(2015, 6, day).atTime(10, 0).toInstant(java.time.ZoneOffset.UTC);

            UUID oid =
                    insertOrder(
                            "ORD-ORC-" + i,
                            wh.getId(),
                            null,
                            refused ? "REFUSED" : "DELIVERED",
                            sub,
                            bd("0.00"),
                            shipFee,
                            sub.add(shipFee),
                            owner.getId(),
                            ts);
            insertOrderLine(oid, 0, variantId, qty, bd("200.00"), sub, bd("75.00"));
            insertOrderStatus(oid, "READY_TO_SHIP", "SHIPPED", owner.getId(), ts);
            if (!refused) {
                expectedNetSales = expectedNetSales.add(sub);
                expectedDelivery = expectedDelivery.add(shipFee);
                expectedCogs = expectedCogs.add(bd("75.00").multiply(BigDecimal.valueOf(qty)));
            }
        }

        SqlCounter.reset();
        JsonNode pnl =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/profit-loss")
                                                .param("from", "2015-06-01")
                                                .param("to", "2015-06-30")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        int pnlSqlCount = SqlCounter.get();

        SqlCounter.reset();
        mockMvc.perform(
                        get("/api/v1/reports/overview")
                                .param("from", "2015-06-01")
                                .param("to", "2015-06-30")
                                .cookie(ownerCookie))
                .andExpect(status().isOk());
        int overviewSqlCount = SqlCounter.get();

        // Oracle exact match
        assertEquals(
                0, expectedNetSales.compareTo(pnl.get("current").get("netSales").decimalValue()));
        assertEquals(
                0,
                expectedDelivery.compareTo(
                        pnl.get("current").get("deliveryIncome").decimalValue()));
        assertEquals(0, expectedCogs.compareTo(pnl.get("current").get("cogs").decimalValue()));

        // Statement count must remain small constant regardless of 80 transactions
        assertTrue(pnlSqlCount <= 35, "Expected O(1) SQL statements for P&L, got " + pnlSqlCount);
        assertTrue(
                overviewSqlCount <= 45,
                "Expected O(1) SQL statements for Overview, got " + overviewSqlCount);
    }

    private UUID createVariantWithCost(String sku, BigDecimal cost) {
        String uniq = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        UUID catId = UUID.randomUUID();
        catalogCategoryRepository.save(new Category(catId, "Cat-" + uniq, null, Instant.now()));
        UUID brandId = UUID.randomUUID();
        brandRepository.save(new Brand(brandId, "Brand-" + uniq, Instant.now()));
        UUID prodId = UUID.randomUUID();
        productRepository.save(
                new Product(prodId, "P-" + uniq, "Product-" + uniq, catId, brandId, Instant.now()));
        UUID varId = UUID.randomUUID();
        variantRepository.save(
                new ProductVariant(
                        varId,
                        prodId,
                        sku + "-" + uniq,
                        "Black",
                        "M",
                        null,
                        new BigDecimal("200.00"),
                        Instant.now()));
        variantCostRepository.save(
                new VariantCostHistory(
                        UUID.randomUUID(),
                        varId,
                        cost,
                        Instant.parse("2016-01-01T00:00:00Z"),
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
                INSERT INTO cash_sessions (id, session_number, location_id, cashier_id, opening_cash, opened_at, status, closed_at, closed_by)
                VALUES (?, ?, ?, ?, 0, now(), 'CLOSED', now(), ?)
                """,
                id,
                num + "-" + UUID.randomUUID().toString().substring(0, 5),
                locationId,
                cashierId,
                cashierId);
        return id;
    }

    private void insertSale(
            UUID id,
            String num,
            UUID locId,
            UUID sessionId,
            UUID cashierId,
            BigDecimal subtotal,
            BigDecimal promo,
            BigDecimal manual,
            BigDecimal tax,
            BigDecimal total,
            Instant createdAt) {
        jdbc.update(
                """
                INSERT INTO sales (id, receipt_number, location_id, cash_session_id, cashier_id,
                    subtotal, promotion_discount, manual_discount, tax_total, total,
                    payment_method, idempotency_key, request_hash, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'CASH', ?, 'hash', ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 4),
                locId,
                sessionId,
                cashierId,
                subtotal,
                promo,
                manual,
                tax,
                total,
                id.toString(),
                Timestamp.from(createdAt));
    }

    private void insertSaleLine(
            UUID id,
            UUID saleId,
            int idx,
            UUID variantId,
            int qty,
            BigDecimal listPrice,
            BigDecimal promo,
            BigDecimal manual,
            BigDecimal tax,
            BigDecimal lineTotal,
            BigDecimal unitCost) {
        BigDecimal netUnit = lineTotal.divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP);
        jdbc.update(
                """
                INSERT INTO sale_lines (id, sale_id, line_index, variant_id, product_name_snapshot,
                    sku_snapshot, quantity, list_price, promotion_discount, manual_discount,
                    tax_amount, net_unit_price, line_subtotal, line_total, unit_cost_snapshot)
                VALUES (?, ?, ?, ?, 'Test Prod', 'SKU', ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                saleId,
                idx,
                variantId,
                qty,
                listPrice,
                promo,
                manual,
                tax,
                netUnit,
                lineTotal,
                lineTotal,
                unitCost);
    }

    private void insertSaleReturn(
            UUID id,
            String num,
            UUID saleId,
            UUID locId,
            UUID sessionId,
            UUID createdBy,
            BigDecimal refundAmount,
            Instant createdAt) {
        jdbc.update(
                """
                INSERT INTO sale_returns (id, return_number, sale_id, location_id, reason,
                    refund_method, refund_amount, cash_session_id, idempotency_key, request_hash,
                    created_by, created_at)
                VALUES (?, ?, ?, ?, 'DEFECTIVE', 'CASH', ?, ?, ?, 'hash', ?, ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 5),
                saleId,
                locId,
                refundAmount,
                sessionId,
                id.toString(),
                createdBy,
                Timestamp.from(createdAt));
    }

    private void insertSaleReturnLine(
            UUID id,
            UUID returnId,
            UUID saleLineId,
            UUID variantId,
            int qty,
            BigDecimal refundAmount,
            String disposition) {
        jdbc.update(
                """
                INSERT INTO sale_return_lines (id, sale_return_id, sale_line_id, variant_id,
                    quantity, refund_amount, disposition)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                returnId,
                saleLineId,
                variantId,
                qty,
                refundAmount,
                disposition);
    }

    private void insertStockMovement(
            UUID locId,
            UUID variantId,
            String type,
            int delta,
            BigDecimal unitCost,
            UUID userId,
            Instant createdAt) {
        jdbc.update(
                """
                INSERT INTO stock_movements (id, location_id, variant_id, movement_type,
                    quantity_delta, on_hand_after, unit_cost, created_by, created_at)
                VALUES (?, ?, ?, ?, ?, 0, ?, ?, ?)
                """,
                UUID.randomUUID(),
                locId,
                variantId,
                type,
                delta,
                unitCost,
                userId,
                Timestamp.from(createdAt));
    }

    private UUID insertOrder(
            String num,
            UUID locId,
            UUID fulfillLocId,
            String status,
            BigDecimal subtotal,
            BigDecimal discountTotal,
            BigDecimal shippingFee,
            BigDecimal total,
            UUID userId,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO orders (id, order_number, channel, status, location_id, fulfillment_location_id,
                    customer_name, phone_raw, address, subtotal, discount_total, shipping_fee, total,
                    payment_mode, advance_amount, cod_amount, created_by, created_at)
                VALUES (?, ?, 'ONLINE', ?, ?, ?, 'Customer', '01711111111', 'Dhaka', ?, ?, ?, ?,
                    'COD', 0, ?, ?, ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 4),
                status,
                locId,
                fulfillLocId,
                subtotal,
                discountTotal,
                shippingFee,
                total,
                total,
                userId,
                Timestamp.from(createdAt));
        return id;
    }

    private UUID insertOrderLine(
            UUID orderId,
            int idx,
            UUID variantId,
            int qty,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            BigDecimal unitCostSnapshot) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO order_lines (id, order_id, line_index, variant_id, product_name_snapshot,
                    sku_snapshot, quantity, unit_price, line_total, unit_cost_snapshot)
                VALUES (?, ?, ?, ?, 'Prod', 'SKU', ?, ?, ?, ?)
                """,
                id,
                orderId,
                idx,
                variantId,
                qty,
                unitPrice,
                lineTotal,
                unitCostSnapshot);
        return id;
    }

    private void insertOrderStatus(
            UUID orderId, String from, String to, UUID userId, Instant createdAt) {
        jdbc.update(
                """
                INSERT INTO order_status_history (id, order_id, from_status, to_status,
                    changed_by, actor_label, created_at)
                VALUES (?, ?, ?, ?, ?, 'Owner', ?)
                """,
                UUID.randomUUID(),
                orderId,
                from,
                to,
                userId,
                Timestamp.from(createdAt));
    }

    private UUID insertOrderPayment(
            UUID orderId, String num, BigDecimal amount, UUID userId, Instant recordedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO order_payments (id, payment_number, order_id, method, amount, source,
                    recorded_by, recorded_at)
                VALUES (?, ?, ?, 'BKASH', ?, 'STAFF_ENTERED', ?, ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 5),
                orderId,
                amount,
                userId,
                Timestamp.from(recordedAt));
        return id;
    }

    private void insertPaymentDecision(
            UUID paymentId, String decision, UUID decidedBy, Instant decidedAt) {
        jdbc.update(
                """
                INSERT INTO payment_decisions (id, payment_id, decision, decided_by, decider_kind, decided_at)
                VALUES (?, ?, ?, ?, 'OWNER', ?)
                """,
                UUID.randomUUID(),
                paymentId,
                decision,
                decidedBy,
                Timestamp.from(decidedAt));
    }

    private UUID insertShipment(
            UUID orderId, String num, String consignmentId, UUID userId, Instant bookedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO shipments (id, shipment_number, order_id, courier, source, consignment_id,
                    recipient_name, recipient_phone, recipient_address, cod_amount, booked_by, booked_at)
                VALUES (?, ?, ?, 'PATHAO', 'API', ?, 'Customer', '01711111111', 'Dhaka', 0, ?, ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 5),
                orderId,
                consignmentId + "-" + id.toString().substring(0, 5),
                userId,
                Timestamp.from(bookedAt));
        return id;
    }

    private void insertPartialReturn(
            UUID shipmentId, UUID orderLineId, int qty, UUID userId, Instant recordedAt) {
        jdbc.update(
                """
                INSERT INTO shipment_partial_returns (id, shipment_id, order_line_id, quantity,
                    recorded_by, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                shipmentId,
                orderLineId,
                qty,
                userId,
                Timestamp.from(recordedAt));
    }

    private UUID insertSettlement(
            String num,
            String ref,
            LocalDate receivedOn,
            BigDecimal amountReceived,
            BigDecimal feesTotal,
            UUID userId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO courier_settlements (id, settlement_number, courier, reference,
                    received_on, receive_method, amount_received, fees_total, difference,
                    difference_kind, recorded_by)
                VALUES (?, ?, 'PATHAO', ?, ?, 'BANK', ?, ?, 0, 'NONE', ?)
                """,
                id,
                num + "-" + id.toString().substring(0, 5),
                ref + "-" + id.toString().substring(0, 5),
                java.sql.Date.valueOf(receivedOn),
                amountReceived,
                feesTotal,
                userId);
        return id;
    }

    private void insertSettlementLine(
            UUID settlementId,
            UUID orderId,
            BigDecimal codCollected,
            BigDecimal fee,
            BigDecimal net) {
        jdbc.update(
                """
                INSERT INTO courier_settlement_lines (id, settlement_id, order_id,
                    cod_collected_amount, fee, net)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                settlementId,
                orderId,
                codCollected,
                fee,
                net);
    }

    private void setCostSchedule(
            Cookie ownerCookie,
            UUID locationId,
            UUID catId,
            String month,
            String amount,
            String note)
            throws Exception {
        mockMvc.perform(
                        post("/api/v1/costs/schedules")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":%s,"categoryId":"%s","effectiveMonth":"%s","amount":%s,"note":"%s"}
                                        """
                                                .formatted(
                                                        locationId == null
                                                                ? "null"
                                                                : "\"" + locationId + "\"",
                                                        catId,
                                                        month,
                                                        amount,
                                                        note)))
                .andExpect(status().isCreated());
    }

    private void setCostEntry(
            Cookie ownerCookie,
            UUID locationId,
            UUID catId,
            String month,
            String amount,
            String note)
            throws Exception {
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":%s,"categoryId":"%s","month":"%s","amount":%s,"note":"%s"}
                                        """
                                                .formatted(
                                                        locationId == null
                                                                ? "null"
                                                                : "\"" + locationId + "\"",
                                                        catId,
                                                        month,
                                                        amount,
                                                        note)))
                .andExpect(status().isOk());
    }

    private static void assertMoneyEq(String expected, JsonNode node) {
        assertEquals(0, new BigDecimal(expected).compareTo(node.decimalValue()));
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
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

    private Cookie loginWithPassword(String username, String password) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"identifier":"%s","password":"%s"}
                                                """
                                                        .formatted(username, password)))
                        .andExpect(status().isOk())
                        .andReturn();
        return result.getResponse().getCookie(SESSION_COOKIE);
    }
}
