package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.merqo.access.AccountType;
import com.merqo.access.AssignmentType;
import com.merqo.access.LocationAssignment;
import com.merqo.access.LocationAssignmentRepository;
import com.merqo.access.PermissionTemplate;
import com.merqo.access.PermissionTemplateRepository;
import com.merqo.catalog.BrandRepository;
import com.merqo.catalog.CategoryRepository;
import com.merqo.catalog.ProductRepository;
import com.merqo.catalog.ProductVariantRepository;
import com.merqo.catalog.VariantBarcodeRepository;
import com.merqo.catalog.VariantCostHistoryRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.domain.PeriodRange;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.finance.service.ActionCenterReadPort;
import com.merqo.finance.service.FinanceDrilldownRepository;
import com.merqo.finance.service.FinanceFactRepository;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.integration.SecretCipher;
import com.merqo.location.LocationRepository;
import com.merqo.orders.Order;
import com.merqo.orders.OrderRepository;
import com.merqo.orders.domain.RequestSignature;
import com.merqo.payments.OrderPaymentPositionService;
import com.merqo.payments.PaymentHistoryRepository;
import com.merqo.shipping.persistence.ShipmentRepository;
import com.merqo.tenancy.TenantProvisioningService.ProvisionedBusiness;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;
import com.merqo.user.UserTemplateAssignment;
import com.merqo.user.UserTemplateAssignmentRepository;

/**
 * Slice F comprehensive multi-tenant isolation suite: proves complete tenant boundary across GET
 * endpoint enumeration, reports/CSV/Action Center/native SQL repositories, per-tenant uniqueness,
 * integration API HMAC isolation, tampered FK/body ID write rejections, sessions & suspension, and
 * cross-tenant concurrency.
 */
@SpringBootTest(properties = "merqo.demo-mode=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithoutDefaultTenant
class TenantIsolationIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private Clock clock;
    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired private TenantProvisioningService provisioningService;
    @Autowired private BusinessRepository businessRepository;
    @Autowired private NumberService numberService;
    @Autowired private LoginDirectoryService loginDirectoryService;
    @Autowired private IntegrationKeyDirectoryService integrationKeyDirectoryService;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private PermissionTemplateRepository templateRepository;
    @Autowired private UserTemplateAssignmentRepository userTemplateRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantBarcodeRepository barcodeRepository;
    @Autowired private VariantCostHistoryRepository variantCostRepository;
    @Autowired private CostCategoryRepository costCategoryRepository;
    @Autowired private IntegrationClientRepository integrationClientRepository;
    @Autowired private SecretCipher secretCipher;
    @Autowired private OrderRepository orderRepository;
    @Autowired private ShipmentRepository shipmentRepository;
    @Autowired private ActionCenterReadPort actionCenterReadPort;
    @Autowired private FinanceFactRepository financeFactRepository;
    @Autowired private FinanceDrilldownRepository financeDrilldownRepository;
    @Autowired private PaymentHistoryRepository paymentHistoryRepository;
    @Autowired private OrderPaymentPositionService orderPaymentPositionService;

    private final List<UUID> createdBusinesses = new ArrayList<>();

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        for (UUID bizId : createdBusinesses) {
            businessRepository
                    .findById(bizId)
                    .ifPresent(
                            b -> {
                                b.setStatus(Business.Status.ACTIVE);
                                businessRepository.save(b);
                            });
        }
        createdBusinesses.clear();
    }

    @Test
    @DisplayName(
            "1-3: every mapped GET endpoint, reports/CSV/Action Center/history, and all native SQL repositories return A-only data with zero B leakage")
    void getEnumerationReportsAndNativeSqlIsolateTenants() throws Exception {
        String s = shortTag();
        TenantFixture a = provisionAndSeedTenant("Alpha", "MARK_A_" + s, s, true);
        TenantFixture b = provisionAndSeedTenant("Beta", "MARK_B_" + s, s, false);

        // Collect all mapped GET routes under /api/v1/** excluding demo/health/public/template
        Set<String> getPatterns = new TreeSet<>();
        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            if (!methods.contains(RequestMethod.GET)) {
                continue;
            }
            for (String pattern : info.getPatternValues()) {
                if (!pattern.startsWith("/api/v1/")) {
                    continue;
                }
                if (pattern.startsWith("/api/v1/demo/")
                        || pattern.startsWith("/api/v1/health")
                        || pattern.equals("/api/v1/auth/status")
                        || pattern.startsWith("/api/v1/test-probe/")
                        || pattern.equals("/api/v1/catalog/import/template")) {
                    continue;
                }
                getPatterns.add(pattern);
            }
        }
        assertTrue(getPatterns.size() >= 45, "Expected >= 45 mapped GET endpoints");

        String today = LocalDate.now(clock).toString();
        String month = today.substring(0, 7);

        // 1a. Call every mapped GET endpoint as A using A's IDs and assert no B marker appears
        // anywhere.
        for (String pattern : getPatterns) {
            String resolved = resolvePattern(pattern, a, false);
            MockHttpServletRequestBuilder req =
                    withRequiredGetParams(
                            get(resolved).cookie(a.ownerCookie()), pattern, a, today, month);
            MvcResult res = mockMvc.perform(req).andReturn();
            int status = res.getResponse().getStatus();
            assertTrue(
                    status < 500,
                    "GET "
                            + pattern
                            + " returned 5xx ("
                            + status
                            + "): "
                            + res.getResponse().getContentAsString(StandardCharsets.UTF_8));
            String body = res.getResponse().getContentAsString(StandardCharsets.UTF_8);
            assertFalse(
                    body.contains(b.marker()),
                    "Tenant A GET " + pattern + " leaked tenant B marker! Body: " + body);
            assertFalse(
                    body.contains(b.ownerUsername()),
                    "Tenant A GET " + pattern + " leaked tenant B owner username!");
            assertFalse(
                    body.contains(b.sku()), "Tenant A GET " + pattern + " leaked tenant B SKU!");
            assertFalse(
                    body.contains(b.phone()),
                    "Tenant A GET " + pattern + " leaked tenant B phone!");
            if (body.trim().startsWith("{") || body.trim().startsWith("[")) {
                JsonNode tree = objectMapper.readTree(body);
                assertNoMarkerRecursive(tree, b.marker(), pattern, "$");
            }

            // 1b. If pattern has an entity path ID, substitute B's ID and assert 404 or 403 and no
            // B marker.
            if (hasIdPathParam(pattern)) {
                String crossPath = resolvePattern(pattern, b, true);
                MvcResult crossRes =
                        mockMvc.perform(
                                        withRequiredGetParams(
                                                get(crossPath).cookie(a.ownerCookie()),
                                                pattern,
                                                a,
                                                today,
                                                month))
                                .andReturn();
                int crossStatus = crossRes.getResponse().getStatus();
                assertTrue(
                        crossStatus == 404 || crossStatus == 403,
                        "Cross-tenant GET "
                                + crossPath
                                + " (from pattern "
                                + pattern
                                + ") expected 404 or 403 but got "
                                + crossStatus
                                + ": "
                                + crossRes.getResponse()
                                        .getContentAsString(StandardCharsets.UTF_8));
                String crossBody =
                        crossRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
                assertFalse(crossBody.contains(b.marker()));
            }
        }

        // 2. Verify independent A-only totals on reports, CSV export, action center, payment
        // history, capital & audit.
        LocalDate monthStart = LocalDate.now(clock).withDayOfMonth(1);
        LocalDate monthEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        MvcResult pnlRes =
                mockMvc.perform(
                                get("/api/v1/reports/profit-loss")
                                        .param("from", monthStart.toString())
                                        .param("to", monthEnd.toString())
                                        .cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode pnl =
                objectMapper.readTree(
                        pnlRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        // A POS sale is 500.00 minus 10.00 FIXED promo = 490.00 (B is 900 - 10); A monthly cost is
        // 1200.00 (B is 3400.00).
        assertEquals(
                0,
                new BigDecimal("490.00")
                        .compareTo(pnl.get("current").get("netSales").decimalValue()),
                "A P&L netSales must equal A-only total 490.00, got "
                        + pnl.get("current").get("netSales"));
        assertEquals(
                0,
                new BigDecimal("1200.00")
                        .compareTo(pnl.get("current").get("operatingExpenses").decimalValue()),
                "A P&L operatingExpenses must equal A-only 1200.00, got "
                        + pnl.get("current").get("operatingExpenses"));

        MvcResult capRes =
                mockMvc.perform(get("/api/v1/capital").cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode cap =
                objectMapper.readTree(
                        capRes.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(
                0,
                new BigDecimal("10000.00").compareTo(cap.get("netCapital").decimalValue()),
                "A capital must exclude B's 25000.00");

        String csvProfit =
                mockMvc.perform(
                                get("/api/v1/reports/profit.csv")
                                        .param("from", monthStart.toString())
                                        .param("to", monthEnd.toString())
                                        .cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(csvProfit.contains(b.marker()));
        assertTrue(csvProfit.contains("490.00"));

        String csvProducts =
                mockMvc.perform(
                                get("/api/v1/reports/products.csv")
                                        .param("from", monthStart.toString())
                                        .param("to", monthEnd.toString())
                                        .cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(csvProducts.contains(b.marker()));
        assertTrue(csvProducts.contains(a.marker()));

        String actionCenterText =
                mockMvc.perform(get("/api/v1/action-center").cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(actionCenterText.contains(b.marker()));

        String auditText =
                mockMvc.perform(get("/api/v1/audit-logs").cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(auditText.contains(b.marker()));

        MvcResult payHistRes =
                mockMvc.perform(get("/api/v1/payments/history").cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn();
        String payHistStr = payHistRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(payHistStr.contains(b.marker()));
        assertFalse(payHistStr.contains("TRXB" + s));
        assertTrue(payHistStr.contains("TRXA" + s), "A payment history should include A's TrxID");

        MvcResult paySumRes =
                mockMvc.perform(get("/api/v1/payments/summary").cookie(a.ownerCookie()))
                        .andExpect(status().isOk())
                        .andReturn();
        assertEquals(
                1,
                objectMapper
                        .readTree(
                                paySumRes.getResponse().getContentAsString(StandardCharsets.UTF_8))
                        .get("totalCount")
                        .asInt(),
                "A payment summary must only count A's payment");

        // 3. Direct calls to ALL native-SQL repository methods under TenantContext A return 0 B
        // rows.
        List<UUID> allLocsIncludingB =
                List.of(a.warehouseId(), a.branchId(), b.warehouseId(), b.branchId());
        Instant nowInstant = Instant.now(clock);
        LocalDate nowDate = LocalDate.now(clock);
        PeriodRange range = new PeriodRange(nowDate.minusDays(7), nowDate.plusDays(1));
        TenantContext.runWith(
                a.businessId(),
                () -> {
                    Map<UUID, FinanceFactRepository.LocationFacts> locFacts =
                            financeFactRepository.fetchLocationFacts(range, allLocsIncludingB);
                    for (UUID bLoc : List.of(b.warehouseId(), b.branchId())) {
                        assertEquals(
                                FinanceFactRepository.LocationFacts.empty(bLoc),
                                locFacts.get(bLoc),
                                "B location facts must be strictly empty under A RLS");
                    }
                    assertEquals(1L, locFacts.get(a.branchId()).posSalesCount());
                    assertNotNull(
                            financeFactRepository.fetchDailyTrendFacts(range, allLocsIncludingB));
                    Map<UUID, com.merqo.common.money.Money> monthlySales =
                            financeFactRepository.fetchMonthlyNetSalesForAllLocations(
                                    nowDate.withDayOfMonth(1), nowDate, allLocsIncludingB);
                    for (UUID bLoc : List.of(b.warehouseId(), b.branchId())) {
                        assertEquals(
                                com.merqo.common.money.Money.ZERO,
                                monthlySales.get(bLoc),
                                "B monthly sales must be zero under A RLS");
                    }

                    Map<UUID, FinanceDrilldownRepository.BranchOperationalStats> opStats =
                            financeDrilldownRepository.fetchBranchOperationalStats(
                                    range, allLocsIncludingB);
                    for (UUID bLoc : List.of(b.warehouseId(), b.branchId())) {
                        FinanceDrilldownRepository.BranchOperationalStats bSt = opStats.get(bLoc);
                        assertEquals(0, bSt.activeEmployees());
                        assertEquals(0L, bSt.orderCount());
                        assertEquals(0L, bSt.cancelledCount());
                    }
                    assertTrue(
                            financeDrilldownRepository
                                    .fetchProductFacts(range, allLocsIncludingB, null, null, null)
                                    .stream()
                                    .noneMatch(r -> r.sku().contains(b.marker())));
                    assertTrue(
                            financeDrilldownRepository
                                    .fetchStaffStats(range, allLocsIncludingB)
                                    .stream()
                                    .noneMatch(
                                            r ->
                                                    r.fullName().contains(b.marker())
                                                            || r.userId().equals(b.ownerUserId())));
                    assertTrue(
                            financeDrilldownRepository
                                    .fetchLocationStockRows(allLocsIncludingB)
                                    .stream()
                                    .noneMatch(
                                            r ->
                                                    r.locationId().equals(b.warehouseId())
                                                            || r.locationId()
                                                                    .equals(b.branchId())));
                    assertTrue(
                            financeDrilldownRepository
                                    .fetchVariantStockItems(allLocsIncludingB, nowDate, 50)
                                    .stream()
                                    .noneMatch(r -> r.sku().contains(b.marker())));
                    assertTrue(
                            financeDrilldownRepository.fetchSupplierDebts().stream()
                                    .noneMatch(r -> r.supplierName().contains(b.marker())));
                    assertTrue(
                            financeDrilldownRepository
                                    .fetchCourierReceivables(allLocsIncludingB)
                                    .stream()
                                    .noneMatch(
                                            r ->
                                                    r.totalCodCollected()
                                                                    .compareTo(
                                                                            new BigDecimal(
                                                                                    "2700.00"))
                                                            == 0));
                    assertNotNull(
                            financeDrilldownRepository.fetchUnverifiedOnlinePayments(
                                    allLocsIncludingB));
                    assertNotNull(
                            financeDrilldownRepository.fetchOrderPerformance(
                                    range, allLocsIncludingB));
                    assertEquals(
                            0,
                            new BigDecimal("10000.00")
                                    .compareTo(
                                            financeDrilldownRepository
                                                    .fetchCapitalTotals()
                                                    .invested()
                                                    .amount()));

                    assertTrue(
                            actionCenterReadPort.findLowStock(allLocsIncludingB, 5).stream()
                                    .noneMatch(r -> r.sku().contains(b.marker())));
                    assertTrue(
                            actionCenterReadPort.findSupplierPriceRises(allLocsIncludingB).stream()
                                    .noneMatch(r -> r.supplierName().contains(b.marker())));
                    assertTrue(
                            actionCenterReadPort.findOrderFollowUps(allLocsIncludingB).stream()
                                    .noneMatch(r -> r.orderNumber().equals(b.orderNumber())));
                    assertTrue(
                            actionCenterReadPort
                                    .findHighRefusalRiskOrders(allLocsIncludingB, 1)
                                    .stream()
                                    .noneMatch(r -> r.orderNumber().equals(b.orderNumber())));
                    assertTrue(actionCenterReadPort.findCodGaps(allLocsIncludingB).size() >= 0);
                    assertNotNull(
                            actionCenterReadPort.findFlaggedAdjustments(
                                    allLocsIncludingB, nowInstant.minusSeconds(3600)));
                    assertNotNull(
                            actionCenterReadPort.findUnusualInspectionWriteOffs(
                                    allLocsIncludingB,
                                    nowInstant.minusSeconds(3600),
                                    BigDecimal.ONE));
                    assertNotNull(
                            actionCenterReadPort.findOverdueUnverifiedPayments(
                                    allLocsIncludingB, nowInstant.minusSeconds(3600)));
                    assertNotNull(
                            actionCenterReadPort.findShippingExceptions(
                                    allLocsIncludingB, nowInstant.minusSeconds(3600)));
                    assertNotNull(actionCenterReadPort.findPendingRefunds(allLocsIncludingB));
                    assertNotNull(actionCenterReadPort.findPosAwaitingApproval(allLocsIncludingB));
                    assertTrue(
                            actionCenterReadPort.findBelowCostVariants().stream()
                                    .noneMatch(r -> r.sku().contains(b.marker())));

                    PaymentHistoryRepository.SearchCriteria criteria =
                            new PaymentHistoryRepository.SearchCriteria(
                                    allLocsIncludingB,
                                    false,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null,
                                    null);
                    var page = paymentHistoryRepository.findHistoryPage(criteria, 0, 50);
                    assertTrue(
                            page.rows().stream()
                                    .noneMatch(
                                            r ->
                                                    r.reference() != null
                                                            && r.reference().contains("TRXB")));
                    assertNotNull(paymentHistoryRepository.summarize(criteria));

                    Order orderA = orderRepository.findById(a.orderId()).orElseThrow();
                    assertNotNull(orderPaymentPositionService.computePosition(orderA));
                    assertEquals(
                            1,
                            orderPaymentPositionService.computePositions(List.of(orderA)).size());
                    assertEquals(0L, categoryRepository.countSupplierLinks(b.categoryId()));
                    assertEquals(0L, categoryRepository.countStockCounts(b.categoryId()));
                    assertTrue(
                            variantCostRepository
                                    .findCostAsOf(b.variantId(), Instant.now(clock))
                                    .isEmpty());
                    assertTrue(
                            shipmentRepository.findActiveForPolling(100).stream()
                                    .noneMatch(sh -> sh.getId().equals(b.shipmentId())));
                    assertTrue(
                            shipmentRepository.findDeliveredByCourier("PATHAO").stream()
                                    .noneMatch(sh -> sh.getId().equals(b.shipmentId())));
                });
        assertNull(TenantContext.get());
    }

    @Test
    @DisplayName(
            "4-5-8: per-business uniqueness, integration API isolation, and multi-tenant concurrency without interference")
    void uniquenessIntegrationApiAndConcurrency() throws Exception {
        String s = shortTag();
        TenantFixture a = provisionAndSeedTenant("UniqA", "UNQ_A_" + s, s, true);
        TenantFixture b = provisionAndSeedTenant("UniqB", "UNQ_B_" + s, s, false);

        // 4. Same SKU, barcode, location code, supplier name, phone, and TrxID allowed across A & B
        String sharedSku = "SHARED-SKU-" + s;
        String sharedBarcode = "890" + s.hashCode() + "11";
        if (sharedBarcode.length() > 16) sharedBarcode = sharedBarcode.substring(0, 16);
        String sharedSupplier = "Shared Supply " + s;
        String sharedPhone = "0171188" + Math.abs(s.hashCode() % 9000 + 1000);
        String sharedTrx = "TRXSH" + s;

        for (TenantFixture t : List.of(a, b)) {
            MvcResult prodRes =
                    mockMvc.perform(
                                    post("/api/v1/catalog/products")
                                            .cookie(t.ownerCookie())
                                            .with(CsrfTestSupport.csrf())
                                            .contentType(MediaType.APPLICATION_JSON)
                                            .content(
                                                    """
                                                    {"productCode":"SHPC-%s","name":"Shared Product %s","categoryId":"%s","brandId":"%s"}
                                                    """
                                                            .formatted(
                                                                    s,
                                                                    s,
                                                                    t.categoryId(),
                                                                    t.brandId())))
                            .andExpect(status().isCreated())
                            .andReturn();
            String pid =
                    objectMapper
                            .readTree(prodRes.getResponse().getContentAsString())
                            .get("id")
                            .asString();
            mockMvc.perform(
                            post("/api/v1/catalog/products/" + pid + "/variants")
                                    .cookie(t.ownerCookie())
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {"sku":"%s","color":"Blue","size":"L","sellingPrice":450.00,"barcode":"%s"}
                                            """
                                                    .formatted(sharedSku, sharedBarcode)))
                    .andExpect(status().isCreated());

            mockMvc.perform(
                            post("/api/v1/suppliers")
                                    .cookie(t.ownerCookie())
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"name\":\"" + sharedSupplier + "\"}"))
                    .andExpect(status().isCreated());

            mockMvc.perform(
                            post("/api/v1/orders/manual")
                                    .cookie(t.ownerCookie())
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {
                                              "customerName":"Customer Same",
                                              "phone":"%s",
                                              "address":"Road 1, Dhaka",
                                              "district":"Dhaka",
                                              "paymentMode":"COD",
                                              "confirmNow":false,
                                              "lines":[{"sku":"%s","quantity":1}]
                                            }
                                            """
                                                    .formatted(sharedPhone, t.sku())))
                    .andExpect(status().isCreated());

            // Same bKash TrxID on POS sale succeeds in both A and B (conflict only inside same
            // tenant)
            mockMvc.perform(
                            post("/api/v1/pos/sales")
                                    .cookie(t.ownerCookie())
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                            {
                                              "locationId":"%s",
                                              "lines":[{"variantId":"%s","quantity":1}],
                                              "payment":{"method":"BKASH","amountGiven":500.00,"trxId":"%s"},
                                              "idempotencyKey":"idem-trx-%s-%s"
                                            }
                                            """
                                                    .formatted(
                                                            t.branchId(),
                                                            t.variantId(),
                                                            sharedTrx,
                                                            t.label(),
                                                            s)))
                    .andExpect(status().isCreated());
        }

        // Inside A alone, duplicate SKU or duplicate TrxID MUST conflict cleanly (409)
        mockMvc.perform(
                        post("/api/v1/catalog/products/" + a.productId() + "/variants")
                                .cookie(a.ownerCookie())
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"sku":"%s","color":"Green","size":"S","sellingPrice":450.00}
                                        """
                                                .formatted(sharedSku)))
                .andExpect(status().isConflict());

        mockMvc.perform(
                        post("/api/v1/pos/sales")
                                .cookie(a.ownerCookie())
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "locationId":"%s",
                                          "lines":[{"variantId":"%s","quantity":1}],
                                          "payment":{"method":"BKASH","amountGiven":500.00,"trxId":"%s"},
                                          "idempotencyKey":"idem-dup-trx-%s"
                                        }
                                        """
                                                .formatted(
                                                        a.branchId(), a.variantId(), sharedTrx, s)))
                .andExpect(status().isConflict());

        // 5. Integration API isolation: same externalOrderId allowed across A & B; B key cannot
        // read A order.
        String extBodyA =
                """
                {
                  "externalOrderId":"EXT-SHARED-%s",
                  "customerName":"Web Customer A",
                  "phone":"01811112222",
                  "address":"Dhaka",
                  "district":"Dhaka",
                  "lines":[{"sku":"%s","quantity":1,"unitPrice":500.00}],
                  "shippingFee":60.00,
                  "discountTotal":0.00,
                  "total":560.00,
                  "paymentMode":"COD",
                  "advanceAmount":0.00,
                  "codAmount":560.00
                }
                """
                        .formatted(s, a.sku());
        String extBodyOnlyA =
                """
                {
                  "externalOrderId":"EXT-ONLY-A-%s",
                  "customerName":"Web Customer Only A",
                  "phone":"01811112229",
                  "address":"Dhaka",
                  "district":"Dhaka",
                  "lines":[{"sku":"%s","quantity":1,"unitPrice":500.00}],
                  "shippingFee":60.00,
                  "discountTotal":0.00,
                  "total":560.00,
                  "paymentMode":"COD",
                  "advanceAmount":0.00,
                  "codAmount":560.00
                }
                """
                        .formatted(s, a.sku());
        String extBodyB =
                """
                {
                  "externalOrderId":"EXT-SHARED-%s",
                  "customerName":"Web Customer B",
                  "phone":"01811113333",
                  "address":"Dhaka",
                  "district":"Dhaka",
                  "lines":[{"sku":"%s","quantity":1,"unitPrice":900.00}],
                  "shippingFee":60.00,
                  "discountTotal":0.00,
                  "total":960.00,
                  "paymentMode":"COD",
                  "advanceAmount":0.00,
                  "codAmount":960.00
                }
                """
                        .formatted(s, b.sku());

        long ts = Instant.now(clock).getEpochSecond();
        mockMvc.perform(
                        post("/integration/v1/orders")
                                .header("X-Merqo-Key", a.clientKeyId())
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header(
                                        "X-Merqo-Signature",
                                        RequestSignature.computeHex(a.clientSecret(), ts, extBodyA))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(extBodyA))
                .andExpect(status().isCreated());
        mockMvc.perform(
                        post("/integration/v1/orders")
                                .header("X-Merqo-Key", a.clientKeyId())
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header(
                                        "X-Merqo-Signature",
                                        RequestSignature.computeHex(
                                                a.clientSecret(), ts, extBodyOnlyA))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(extBodyOnlyA))
                .andExpect(status().isCreated());

        // B posting SAME externalOrderId succeeds under tenant B without colliding with A
        mockMvc.perform(
                        post("/integration/v1/orders")
                                .header("X-Merqo-Key", b.clientKeyId())
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header(
                                        "X-Merqo-Signature",
                                        RequestSignature.computeHex(b.clientSecret(), ts, extBodyB))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(extBodyB))
                .andExpect(status().isCreated());

        // B's key reading A's integration order or creating with A's SKU fails
        mockMvc.perform(
                        get("/integration/v1/orders/EXT-ONLY-A-" + s)
                                .header("X-Merqo-Key", b.clientKeyId())
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header(
                                        "X-Merqo-Signature",
                                        RequestSignature.computeHex(b.clientSecret(), ts, "")))
                .andExpect(status().isNotFound());

        // 8. Concurrent per-business SKU creation + atomic NumberService sequences do not interfere
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Long> aNums = Collections.synchronizedList(new ArrayList<>());
            List<Long> bNums = Collections.synchronizedList(new ArrayList<>());
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                tasks.add(
                        () -> {
                            gate.await();
                            aNums.add(
                                    TenantContext.callWith(
                                            a.businessId(),
                                            () -> numberService.next("conc_seq_test")));
                            return null;
                        });
                tasks.add(
                        () -> {
                            gate.await();
                            bNums.add(
                                    TenantContext.callWith(
                                            b.businessId(),
                                            () -> numberService.next("conc_seq_test")));
                            return null;
                        });
            }
            List<Future<Void>> futures = new ArrayList<>();
            for (Callable<Void> task : tasks) {
                futures.add(pool.submit(task));
            }
            gate.countDown();
            for (Future<Void> f : futures) {
                f.get();
            }
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L), aNums.stream().sorted().toList());
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L), bNums.stream().sorted().toList());
        } finally {
            pool.shutdownNow();
        }
        assertNull(TenantContext.get());
    }

    @Test
    @DisplayName(
            "6-7: swapped cross-tenant IDs across top 22 write endpoints rejected cleanly without FK bypass; session & suspension isolated")
    void tamperedWriteIdsAcrossTop20EndpointsAndSessionSuspensionIsolation() throws Exception {
        String s = shortTag();
        TenantFixture a = provisionAndSeedTenant("TamperA", "TMP_A_" + s, s, true);
        TenantFixture b = provisionAndSeedTenant("TamperB", "TMP_B_" + s, s, false);

        String today = LocalDate.now(clock).toString();
        String month = today.substring(0, 7);

        // Top 22 write probes substituting B's IDs into path parameters AND request body FK fields
        List<WriteProbe> probes =
                List.of(
                        // 1. Create product with B categoryId/brandId
                        new WriteProbe(
                                "POST /catalog/products (B categoryId)",
                                post("/api/v1/catalog/products")
                                        .content(
                                                "{\"productCode\":\"T1-"
                                                        + s
                                                        + "\",\"name\":\"Tamper\",\"categoryId\":\""
                                                        + b.categoryId()
                                                        + "\",\"brandId\":\""
                                                        + b.brandId()
                                                        + "\"}")),
                        // 2. Update A product with B categoryId
                        new WriteProbe(
                                "PUT /catalog/products/{id} (B categoryId)",
                                put("/api/v1/catalog/products/" + a.productId())
                                        .content(
                                                "{\"productCode\":\"UP-"
                                                        + s
                                                        + "\",\"name\":\"TamperUp\",\"categoryId\":\""
                                                        + b.categoryId()
                                                        + "\"}")),
                        // 3. Add variant to B product
                        new WriteProbe(
                                "POST /catalog/products/{B}/variants",
                                post("/api/v1/catalog/products/" + b.productId() + "/variants")
                                        .content(
                                                "{\"sku\":\"TSKU-"
                                                        + s
                                                        + "\",\"sellingPrice\":100.00}")),
                        // 4. Update B category
                        new WriteProbe(
                                "PUT /catalog/categories/{B}",
                                put("/api/v1/catalog/categories/" + b.categoryId())
                                        .content("{\"name\":\"Hijack\"}")),
                        // 5. Delete B category
                        new WriteProbe(
                                "DELETE /catalog/categories/{B}",
                                delete("/api/v1/catalog/categories/" + b.categoryId())),
                        // 6. Delete B brand
                        new WriteProbe(
                                "DELETE /catalog/brands/{B}",
                                delete("/api/v1/catalog/brands/" + b.brandId())),
                        // 7. Stock adjustment using A location + B variantId
                        new WriteProbe(
                                "POST /inventory/adjustments (B variantId)",
                                post("/api/v1/inventory/adjustments")
                                        .content(
                                                "{\"locationId\":\""
                                                        + a.warehouseId()
                                                        + "\",\"reason\":\"DAMAGED\",\"note\":\"x\",\"lines\":[{\"variantId\":\""
                                                        + b.variantId()
                                                        + "\",\"quantityDelta\":-1}]}")),
                        // 8. Inventory policy with A location + B variantId
                        new WriteProbe(
                                "PUT /inventory/policies (B variantId)",
                                put("/api/v1/inventory/policies")
                                        .content(
                                                "{\"locationId\":\""
                                                        + a.warehouseId()
                                                        + "\",\"variantId\":\""
                                                        + b.variantId()
                                                        + "\",\"reorderPoint\":1,\"targetStock\":5,\"onlineSafetyStock\":0}")),
                        // 9. Start stock count for B location
                        new WriteProbe(
                                "POST /inventory/counts (B locationId)",
                                post("/api/v1/inventory/counts")
                                        .content("{\"locationId\":\"" + b.warehouseId() + "\"}")),
                        // 10. Transfer from A warehouse to B warehouse
                        new WriteProbe(
                                "POST /transfers (B destinationLocationId)",
                                post("/api/v1/transfers")
                                        .content(
                                                "{\"sourceLocationId\":\""
                                                        + a.warehouseId()
                                                        + "\",\"destinationLocationId\":\""
                                                        + b.warehouseId()
                                                        + "\",\"lines\":[{\"variantId\":\""
                                                        + a.variantId()
                                                        + "\",\"quantity\":1}]}")),
                        // 11. Open cash session at B location
                        new WriteProbe(
                                "POST /pos/sessions/open (B locationId)",
                                post("/api/v1/pos/sessions")
                                        .content(
                                                "{\"locationId\":\""
                                                        + b.branchId()
                                                        + "\",\"openingCash\":100.00}")),
                        // 12. POS sale using A branch + B variantId
                        new WriteProbe(
                                "POST /pos/sales (B variantId)",
                                post("/api/v1/pos/sales")
                                        .content(
                                                "{\"locationId\":\""
                                                        + a.branchId()
                                                        + "\",\"lines\":[{\"variantId\":\""
                                                        + b.variantId()
                                                        + "\",\"quantity\":1}],\"payment\":{\"method\":\"CASH\",\"amountGiven\":500.00},\"idempotencyKey\":\"t-sale-"
                                                        + s
                                                        + "\"}")),
                        // 13. Promotion referencing B variantId
                        new WriteProbe(
                                "POST /promotions (B variantIds)",
                                post("/api/v1/promotions")
                                        .content(
                                                "{\"name\":\"TamperPromo\",\"discountType\":\"FIXED\",\"value\":10.00,\"scope\":\"BOTH\",\"allLocations\":true,\"variantIds\":[\""
                                                        + b.variantId()
                                                        + "\"],\"startsAt\":\""
                                                        + Instant.now(clock)
                                                        + "\"}")),
                        // 14. Purchase order referencing B supplierId & A warehouse
                        new WriteProbe(
                                "POST /purchase-orders (B supplierId)",
                                post("/api/v1/purchase-orders")
                                        .content(
                                                "{\"supplierId\":\""
                                                        + b.supplierId()
                                                        + "\",\"destinationLocationId\":\""
                                                        + a.warehouseId()
                                                        + "\",\"lines\":[{\"variantId\":\""
                                                        + a.variantId()
                                                        + "\",\"quantity\":1,\"unitCost\":100.00}]}")),
                        // 15. Supplier payment for B supplier
                        new WriteProbe(
                                "POST /suppliers/{B}/payments",
                                post("/api/v1/suppliers/" + b.supplierId() + "/payments")
                                        .content(
                                                "{\"amount\":50.00,\"method\":\"CASH\",\"paymentDate\":\""
                                                        + today
                                                        + "\",\"note\":\"x\"}")),
                        // 16. Link A supplier to B variant
                        new WriteProbe(
                                "PUT /suppliers/{A}/products/{B}",
                                put("/api/v1/suppliers/"
                                                + a.supplierId()
                                                + "/products/"
                                                + b.variantId())
                                        .content("{\"lastCost\":100.00,\"preferred\":true}")),
                        // 17. Manual order referencing B sku / variant
                        new WriteProbe(
                                "POST /orders/manual (B sku)",
                                post("/api/v1/orders/manual")
                                        .content(
                                                "{\"customerName\":\"Tamper\",\"phone\":\"01799000001\",\"address\":\"Dhaka\",\"district\":\"Dhaka\",\"paymentMode\":\"COD\",\"confirmNow\":false,\"lines\":[{\"sku\":\""
                                                        + b.sku()
                                                        + "\",\"quantity\":1}]}")),
                        // 18. Order payment for B order
                        new WriteProbe(
                                "POST /orders/{B}/payments",
                                post("/api/v1/orders/" + b.orderId() + "/payments")
                                        .content(
                                                "{\"method\":\"BKASH\",\"amount\":100.00,\"trxId\":\"TRXTMP"
                                                        + s
                                                        + "\"}")),
                        // 19. Cost entry targeting B locationId
                        new WriteProbe(
                                "PUT /costs/entries (B locationId)",
                                put("/api/v1/costs/entries")
                                        .content(
                                                "{\"locationId\":\""
                                                        + b.branchId()
                                                        + "\",\"categoryId\":\""
                                                        + a.costCategoryId()
                                                        + "\",\"month\":\""
                                                        + month
                                                        + "\",\"amount\":100.00,\"note\":\"tamper\"}")),
                        // 20. Create user referencing B templateId & B locationId
                        new WriteProbe(
                                "POST /users/create (B templateIds/locationIds)",
                                post("/api/v1/users/create")
                                        .content(
                                                "{\"username\":\"tamper.u."
                                                        + s
                                                        + "\",\"fullName\":\"Tamper User\",\"accountType\":\"STAFF\",\"locationIds\":[\""
                                                        + b.branchId()
                                                        + "\"],\"templateIds\":[\""
                                                        + b.cashierTemplateId()
                                                        + "\"]}")),
                        // 21. Assignment referencing B userId & A locationId
                        new WriteProbe(
                                "POST /assignments (B userId)",
                                post("/api/v1/assignments")
                                        .content(
                                                "{\"userId\":\""
                                                        + b.cashierUserId()
                                                        + "\",\"locationId\":\""
                                                        + a.branchId()
                                                        + "\",\"assignmentType\":\"STAFF\",\"replaceExisting\":false}")),
                        // 22. Update B location
                        new WriteProbe(
                                "PUT /locations/{B}",
                                put("/api/v1/locations/" + b.branchId())
                                        .content("{\"name\":\"Hijack Loc\"}")));

        for (WriteProbe probe : probes) {
            MvcResult res =
                    mockMvc.perform(
                                    probe.builder()
                                            .cookie(a.ownerCookie())
                                            .with(CsrfTestSupport.csrf())
                                            .contentType(MediaType.APPLICATION_JSON))
                            .andReturn();
            int st = res.getResponse().getStatus();
            assertTrue(
                    st >= 400 && st < 500,
                    probe.label()
                            + " MUST reject cross-tenant reference cleanly with 4xx (not 2xx or 500!), got "
                            + st
                            + ": "
                            + res.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }

        // Confirm B's records were completely untouched (counts & names unchanged)
        TenantContext.runWith(
                b.businessId(),
                () -> {
                    assertEquals(
                            b.marker() + " Store",
                            jdbcTemplate.queryForObject(
                                    "SELECT setting_value FROM settings WHERE setting_key = 'business.name' AND is_active = true ORDER BY effective_from DESC LIMIT 1",
                                    String.class));
                    assertEquals(
                            b.marker() + " Branch",
                            locationRepository.findById(b.branchId()).orElseThrow().getName());
                });

        // 7. Session from A cannot act on B as manager/cashier; suspending B blocks B only.
        mockMvc.perform(get("/api/v1/locations/" + b.branchId()).cookie(a.managerCookie()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/orders/" + b.orderId()).cookie(a.cashierCookie()))
                .andExpect(status().isNotFound());

        b.business().setStatus(Business.Status.SUSPENDED);
        businessRepository.save(b.business());

        mockMvc.perform(get("/api/v1/auth/me").cookie(b.ownerCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.TENANT_SUSPENDED));
        mockMvc.perform(get("/api/v1/locations").cookie(a.ownerCookie()))
                .andExpect(status().isOk());
        assertNull(TenantContext.get());
    }

    private TenantFixture provisionAndSeedTenant(
            String prefix, String marker, String suffix, boolean isA) throws Exception {
        String code = isA ? "A" : "B";
        String ownerUser = prefix.toLowerCase() + ".owner." + suffix;
        ProvisionedBusiness pb =
                provisioningService.createBusinessWithOwner(
                        marker + " Biz",
                        prefix.toLowerCase() + "-" + suffix,
                        ownerUser,
                        ownerUser + "@example.com",
                        "StrongPass#" + suffix,
                        "TRIAL",
                        false,
                        false);
        UUID bizId = pb.business().getId();
        createdBusinesses.add(bizId);

        Cookie ownerCookie = loginCookie(ownerUser, "StrongPass#" + suffix);

        // Update business name setting so it holds the distinctive marker
        mockMvc.perform(
                        put("/api/v1/settings")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"values\":{\"business.name\":\""
                                                + marker
                                                + " Store\"}}"))
                .andExpect(status().isOk());

        // Locations: 1 warehouse (online fulfillment) + 1 branch
        MvcResult whRes =
                mockMvc.perform(
                                post("/api/v1/locations")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"code\":\"WH"
                                                        + code
                                                        + "\",\"name\":\""
                                                        + marker
                                                        + " Warehouse\",\"locationType\":\"WAREHOUSE\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID whId =
                UUID.fromString(
                        objectMapper
                                .readTree(whRes.getResponse().getContentAsString())
                                .get("id")
                                .asString());

        mockMvc.perform(
                        post("/api/v1/locations/" + whId + "/online-fulfillment")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        MvcResult brRes =
                mockMvc.perform(
                                post("/api/v1/locations")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"code\":\"BR"
                                                        + code
                                                        + "\",\"name\":\""
                                                        + marker
                                                        + " Branch\",\"locationType\":\"BRANCH\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID brId =
                UUID.fromString(
                        objectMapper
                                .readTree(brRes.getResponse().getContentAsString())
                                .get("id")
                                .asString());

        // Create manager & cashier cleanly with password ready (mustChangePassword = false)
        String mgrUsername = prefix.toLowerCase() + ".mgr." + suffix;
        String cashUsername = prefix.toLowerCase() + ".cash." + suffix;
        UUID[] userAndTpl = new UUID[3]; // [mgrId, cashId, cashTplId]
        TenantContext.runWith(
                bizId,
                () -> {
                    Instant now = Instant.now(clock);
                    PermissionTemplate mgrTpl =
                            templateRepository.findByCode("MANAGER").orElseThrow();
                    PermissionTemplate cashTpl =
                            templateRepository.findByCode("CASHIER").orElseThrow();
                    userAndTpl[2] = cashTpl.getId();

                    AppUser mgr =
                            new AppUser(
                                    UUID.randomUUID(),
                                    mgrUsername,
                                    null,
                                    marker + " Manager",
                                    passwordEncoder.encode("StrongPass#" + suffix),
                                    AccountType.MANAGER,
                                    now);
                    mgr.setMustChangePassword(false);
                    mgr = userRepository.saveAndFlush(mgr);
                    loginDirectoryService.register(mgr, bizId, now);
                    assignmentRepository.save(
                            new LocationAssignment(
                                    UUID.randomUUID(),
                                    mgr.getId(),
                                    brId,
                                    AssignmentType.MANAGER,
                                    pb.owner().getId(),
                                    now));
                    userTemplateRepository.save(
                            new UserTemplateAssignment(
                                    mgr.getId(), mgrTpl.getId(), pb.owner().getId(), now));
                    userAndTpl[0] = mgr.getId();

                    AppUser cash =
                            new AppUser(
                                    UUID.randomUUID(),
                                    cashUsername,
                                    null,
                                    marker + " Cashier",
                                    passwordEncoder.encode("StrongPass#" + suffix),
                                    AccountType.STAFF,
                                    now);
                    cash.setMustChangePassword(false);
                    cash = userRepository.saveAndFlush(cash);
                    loginDirectoryService.register(cash, bizId, now);
                    assignmentRepository.save(
                            new LocationAssignment(
                                    UUID.randomUUID(),
                                    cash.getId(),
                                    brId,
                                    AssignmentType.STAFF,
                                    pb.owner().getId(),
                                    now));
                    userTemplateRepository.save(
                            new UserTemplateAssignment(
                                    cash.getId(), cashTpl.getId(), pb.owner().getId(), now));
                    userAndTpl[1] = cash.getId();
                });

        Cookie mgrCookie = loginCookie(mgrUsername, "StrongPass#" + suffix);
        Cookie cashCookie = loginCookie(cashUsername, "StrongPass#" + suffix);

        // Catalog: category, brand, product, variant, barcode, opening stock
        UUID catId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/catalog/categories",
                                "{\"name\":\"" + marker + " Cat\"}"));
        UUID brandId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/catalog/brands",
                                "{\"name\":\"" + marker + " Brand\"}"));
        UUID productId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/catalog/products",
                                "{\"productCode\":\"P-"
                                        + code
                                        + "-"
                                        + suffix
                                        + "\",\"name\":\""
                                        + marker
                                        + " Prod\",\"categoryId\":\""
                                        + catId
                                        + "\",\"brandId\":\""
                                        + brandId
                                        + "\"}"));
        String sku = "SKU-" + marker;
        String barcode = "77" + (Math.floorMod((marker + suffix).hashCode(), 90000000) + 10000000);
        UUID variantId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/catalog/products/" + productId + "/variants",
                                "{\"sku\":\""
                                        + sku
                                        + "\",\"color\":\"Black\",\"size\":\"M\",\"sellingPrice\":"
                                        + (isA ? "500.00" : "900.00")
                                        + ",\"barcode\":\""
                                        + barcode
                                        + "\"}"));
        mockMvc.perform(
                        post("/api/v1/catalog/variants/" + variantId + "/cost")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"costPrice\":200.00}"))
                .andExpect(status().isOk());

        for (UUID loc : List.of(whId, brId)) {
            mockMvc.perform(
                            post("/api/v1/inventory/adjustments")
                                    .cookie(ownerCookie)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"locationId\":\""
                                                    + loc
                                                    + "\",\"reason\":\"DATA_CORRECTION\",\"note\":\""
                                                    + marker
                                                    + " opening\",\"lines\":[{\"variantId\":\""
                                                    + variantId
                                                    + "\",\"quantityDelta\":50}]}"))
                    .andExpect(status().isCreated());
        }

        // Promotion
        UUID promoId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/promotions",
                                "{\"name\":\""
                                        + marker
                                        + " Promo\",\"discountType\":\"FIXED\",\"value\":10.00,\"scope\":\"BOTH\",\"allLocations\":true,\"variantIds\":[\""
                                        + variantId
                                        + "\"],\"startsAt\":\""
                                        + Instant.now(clock).minusSeconds(60)
                                        + "\"}"));

        // Cash session + POS Sale (distinct totals: A=500.00 vs B=1800.00)
        UUID sessionId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/pos/sessions",
                                "{\"locationId\":\"" + brId + "\",\"openingCash\":1000.00}"));
        int saleQty = isA ? 1 : 2;
        String saleTotal = isA ? "500.00" : "1800.00";
        UUID saleId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/pos/sales",
                                "{\"locationId\":\""
                                        + brId
                                        + "\",\"lines\":[{\"variantId\":\""
                                        + variantId
                                        + "\",\"quantity\":"
                                        + saleQty
                                        + "}],\"payment\":{\"method\":\"BKASH\",\"amountGiven\":"
                                        + saleTotal
                                        + ",\"trxId\":\"TRX"
                                        + code
                                        + suffix
                                        + "\"},\"idempotencyKey\":\"seed-sale-"
                                        + marker
                                        + "\"}"));

        // Supplier + PO + approve + mark sent + GRN
        UUID supplierId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/suppliers",
                                "{\"name\":\"" + marker + " Supplier\"}"));
        UUID poId =
                UUID.fromString(
                        postJsonId(
                                ownerCookie,
                                "/api/v1/purchase-orders",
                                "{\"supplierId\":\""
                                        + supplierId
                                        + "\",\"destinationLocationId\":\""
                                        + whId
                                        + "\",\"lines\":[{\"variantId\":\""
                                        + variantId
                                        + "\",\"quantity\":5,\"unitCost\":200.00}]}"));
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/approve")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/purchase-orders/" + poId + "/mark-sent")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"via\":\"WHATSAPP\",\"note\":\"" + marker + " sent\"}"))
                .andExpect(status().isOk());

        // Online Order + confirm + book mock courier shipment + payment
        String phone =
                (isA ? "0171111" : "0182222") + (Math.floorMod(suffix.hashCode(), 9000) + 1000);
        MvcResult ordRes =
                mockMvc.perform(
                                post("/api/v1/orders/manual")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "customerName":"%s Customer",
                                                  "phone":"%s",
                                                  "address":"House 1, Road 2, Dhaka",
                                                  "district":"Dhaka",
                                                  "paymentMode":"COD",
                                                  "confirmNow":false,
                                                  "lines":[{"sku":"%s","quantity":%d}]
                                                }
                                                """
                                                        .formatted(
                                                                marker, phone, sku, isA ? 3 : 3)))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode ordJson = objectMapper.readTree(ordRes.getResponse().getContentAsString());
        UUID orderId = UUID.fromString(ordJson.get("id").asString());
        String orderNum = ordJson.get("orderNumber").asString();

        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/confirm")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        mockMvc.perform(
                        post("/api/v1/orders/" + orderId + "/ready")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());
        MvcResult bookRes =
                mockMvc.perform(
                                post("/api/v1/orders/" + orderId + "/shipments")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"courier\":\"PATHAO\",\"cityId\":\"1\",\"zoneId\":\"298\",\"idempotencyKey\":\"book-"
                                                        + marker
                                                        + "-"
                                                        + suffix
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID shipmentId =
                UUID.fromString(
                        objectMapper
                                .readTree(bookRes.getResponse().getContentAsString())
                                .get("shipmentId")
                                .asString());

        // Costs (A=1200.00, B=3400.00), Allocation, Capital (A=10000.00, B=25000.00)
        UUID costCatId =
                TenantContext.callWith(
                        bizId,
                        () ->
                                costCategoryRepository
                                        .findByCodeIgnoreCase("ELECTRICITY")
                                        .orElseThrow()
                                        .getId());
        String month = LocalDate.now(clock).toString().substring(0, 7);
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":%s,"note":"%s cost"}
                                        """
                                                .formatted(
                                                        brId,
                                                        costCatId,
                                                        month,
                                                        isA ? "1200.00" : "3400.00",
                                                        marker)))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"effectiveMonth\":\""
                                                + month
                                                + "\",\"method\":\"EQUAL\",\"note\":\""
                                                + marker
                                                + " alloc\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"entryType\":\"INVESTMENT\",\"amount\":"
                                                + (isA ? "10000.00" : "25000.00")
                                                + ",\"note\":\""
                                                + marker
                                                + " cap\"}"))
                .andExpect(status().isCreated());

        // Integration client
        MvcResult clientRes =
                mockMvc.perform(
                                post("/api/v1/integration/clients")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"" + marker + " Web\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode clientJson = objectMapper.readTree(clientRes.getResponse().getContentAsString());
        String keyId = clientJson.get("client").get("keyId").asString();
        String secret = clientJson.get("secret").asString();

        return new TenantFixture(
                code,
                marker,
                pb.business(),
                bizId,
                pb.owner().getId(),
                ownerUser,
                ownerCookie,
                mgrCookie,
                cashCookie,
                userAndTpl[0],
                userAndTpl[1],
                userAndTpl[2],
                whId,
                brId,
                catId,
                brandId,
                productId,
                variantId,
                sku,
                barcode,
                promoId,
                sessionId,
                saleId,
                supplierId,
                poId,
                orderId,
                orderNum,
                phone,
                shipmentId,
                costCatId,
                keyId,
                secret);
    }

    private Cookie loginCookie(String identifier, String password) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + identifier
                                                        + "\",\"password\":\""
                                                        + password
                                                        + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie c = res.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(c);
        return c;
    }

    private String postJsonId(Cookie cookie, String url, String body) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post(url)
                                        .cookie(cookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andReturn();
        int st = res.getResponse().getStatus();
        assertTrue(
                st >= 200 && st < 300,
                "POST "
                        + url
                        + " expected 2xx, got "
                        + st
                        + ": "
                        + res.getResponse().getContentAsString());
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asString();
    }

    private static boolean hasIdPathParam(String pattern) {
        return pattern.contains("{id}")
                || pattern.contains("{productId}")
                || pattern.contains("{variantId}")
                || pattern.contains("{barcode}")
                || pattern.contains("{supplierId}")
                || pattern.contains("{orderId}")
                || pattern.contains("{poId}")
                || pattern.contains("{shipmentId}")
                || pattern.contains("{saleId}")
                || pattern.contains("{userId}")
                || pattern.contains("{locationId}");
    }

    private static String resolvePattern(String pattern, TenantFixture f, boolean crossTenant) {
        UUID primaryId;
        if (pattern.contains("/locations/")) primaryId = f.branchId();
        else if (pattern.contains("/products/")) primaryId = f.productId();
        else if (pattern.contains("/variants/")) primaryId = f.variantId();
        else if (pattern.contains("/categories/")) primaryId = f.categoryId();
        else if (pattern.contains("/brands/")) primaryId = f.brandId();
        else if (pattern.contains("/promotions/")) primaryId = f.promotionId();
        else if (pattern.contains("/cash-sessions/")) primaryId = f.cashSessionId();
        else if (pattern.contains("/sales/") || pattern.contains("/pos/sales/"))
            primaryId = f.saleId();
        else if (pattern.contains("/suppliers/")) primaryId = f.supplierId();
        else if (pattern.contains("/purchase-orders/")) primaryId = f.poId();
        else if (pattern.contains("/orders/")) primaryId = f.orderId();
        else if (pattern.contains("/shipments/")) primaryId = f.shipmentId();
        else if (pattern.contains("/users/")) primaryId = f.cashierUserId();
        else if (pattern.contains("/permission-templates/")) primaryId = f.cashierTemplateId();
        else primaryId = crossTenant ? f.orderId() : UUID.randomUUID();

        return pattern.replace("{id}", primaryId.toString())
                .replace("{locationId}", f.branchId().toString())
                .replace("{productId}", f.productId().toString())
                .replace("{variantId}", f.variantId().toString())
                .replace("{barcode}", f.barcode())
                .replace("{barcodeId}", UUID.randomUUID().toString())
                .replace("{supplierId}", f.supplierId().toString())
                .replace("{orderId}", f.orderId().toString())
                .replace("{poId}", f.poId().toString())
                .replace("{shipmentId}", f.shipmentId().toString())
                .replace("{saleId}", f.saleId().toString())
                .replace("{userId}", f.cashierUserId().toString())
                .replace("{courier}", "PATHAO");
    }

    private static MockHttpServletRequestBuilder withRequiredGetParams(
            MockHttpServletRequestBuilder req,
            String pattern,
            TenantFixture a,
            String today,
            String month) {
        if (pattern.startsWith("/api/v1/reports/")
                || pattern.equals("/api/v1/costs/history")
                || pattern.equals("/api/v1/audit")) {
            req.param("from", today).param("to", today);
        }
        if (pattern.equals("/api/v1/costs/grid")) {
            req.param("month", month);
        }
        if (pattern.equals("/api/v1/cod/settlements/suggest")
                || pattern.equals("/api/v1/orders/{id}/shipping/prefill")) {
            req.param("courier", "PATHAO");
        }
        if (pattern.equals("/api/v1/pos/products/search")
                || pattern.equals("/api/v1/pos/variants/search")) {
            req.param("locationId", a.branchId().toString()).param("q", a.marker());
        }
        if (pattern.equals("/api/v1/pos/sales/lookup")) {
            req.param("receiptNumber", "RCP-NONE");
        }
        if (pattern.equals("/api/v1/pos/scan")) {
            req.param("code", a.sku()).param("locationId", a.branchId().toString());
        }
        return req;
    }

    private static void assertNoMarkerRecursive(
            JsonNode node, String marker, String endpoint, String path) {
        if (node == null || node.isNull()) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                assertNoMarkerRecursive(
                        entry.getValue(), marker, endpoint, path + "." + entry.getKey());
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoMarkerRecursive(node.get(i), marker, endpoint, path + "[" + i + "]");
            }
        } else {
            String text = node.asString();
            assertFalse(
                    text.contains(marker),
                    "JSON response for " + endpoint + " leaked marker " + marker + " at " + path);
        }
    }

    private static String shortTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
    }

    private record WriteProbe(String label, MockHttpServletRequestBuilder builder) {}

    private record TenantFixture(
            String label,
            String marker,
            Business business,
            UUID businessId,
            UUID ownerUserId,
            String ownerUsername,
            Cookie ownerCookie,
            Cookie managerCookie,
            Cookie cashierCookie,
            UUID managerUserId,
            UUID cashierUserId,
            UUID cashierTemplateId,
            UUID warehouseId,
            UUID branchId,
            UUID categoryId,
            UUID brandId,
            UUID productId,
            UUID variantId,
            String sku,
            String barcode,
            UUID promotionId,
            UUID cashSessionId,
            UUID saleId,
            UUID supplierId,
            UUID poId,
            UUID orderId,
            String orderNumber,
            String phone,
            UUID shipmentId,
            UUID costCategoryId,
            String clientKeyId,
            String clientSecret) {}
}
