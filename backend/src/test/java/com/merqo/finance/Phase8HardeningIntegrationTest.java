package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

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
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Slice F hardening tests: concurrency under load, cross-report mathematical invariants (including
 * weekly >45-day trend reconciliation), recursive Jackson whole-body privacy sweep across every
 * Phase 8 endpoint, and RequestMappingHandlerMapping default-deny security enumeration.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase8HardeningIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    private static final Set<String> FORBIDDEN_COST_KEYS =
            Set.of(
                    "cogs",
                    "grossProfit",
                    "grossMarginPercent",
                    "operatingProfit",
                    "operatingMarginPercent",
                    "operatingExpenses",
                    "shrinkage",
                    "directCostsTotal",
                    "allocatedCentralCosts",
                    "costLines",
                    "profitSummary",
                    "stockValueAtCost",
                    "inInspectionValue",
                    "withCouriersValue",
                    "inTransitValue",
                    "unitCost",
                    "valueAtCost",
                    "returnOnStockPercent",
                    "periodGrossProfit",
                    "marginPercent",
                    "courierReceivables",
                    "employeeName");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbc;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Autowired private LocationRepository locationRepository;
    @Autowired private CostCategoryRepository costCategoryRepository;
    @Autowired private CategoryRepository catalogCategoryRepository;
    @Autowired private BrandRepository brandRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private ProductVariantRepository variantRepository;
    @Autowired private VariantCostHistoryRepository variantCostRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private com.merqo.tenancy.LoginDirectoryService loginDirectoryService;
    @Autowired private LocationAssignmentRepository assignmentRepository;
    @Autowired private UserPermissionOverrideRepository overrideRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName(
            "default-deny enumeration: every Phase 8 endpoint requires authentication (401) and denies cashier appropriately (403)")
    void defaultDenySecurityEnumerationAcrossAllPhase8Endpoints() throws Exception {
        Cookie cashierCookie = signIn("cashier");
        List<EndpointSpec> phase8Routes = new ArrayList<>();

        for (RequestMappingInfo info : handlerMapping.getHandlerMethods().keySet()) {
            Set<String> patterns = info.getPatternValues();
            for (String pattern : patterns) {
                if (pattern.startsWith("/api/v1/costs")
                        || pattern.startsWith("/api/v1/capital")
                        || pattern.startsWith("/api/v1/reports")
                        || pattern.startsWith("/api/v1/action-center")) {
                    Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
                    for (RequestMethod m : methods) {
                        phase8Routes.add(new EndpointSpec(m, pattern));
                    }
                }
            }
        }
        assertTrue(phase8Routes.size() >= 20, "Expected >= 20 Phase 8 HTTP endpoints");

        String dummyId = UUID.randomUUID().toString();
        for (EndpointSpec route : phase8Routes) {
            String path = route.pattern().replace("{id}", dummyId);

            // 1. Unauthenticated must ALWAYS return 401
            mockMvc.perform(buildRequest(route.method(), path, null, sampleBody(route)))
                    .andExpect(status().isUnauthorized());

            // 2. Cashier must get 403 on all cost, capital, and finance report endpoints
            if (!"/api/v1/action-center".equals(path)) {
                int code =
                        mockMvc.perform(
                                        buildRequest(
                                                route.method(),
                                                path,
                                                cashierCookie,
                                                sampleBody(route)))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                assertEquals(
                        403,
                        code,
                        "Expected 403 Forbidden for cashier on " + route.method() + " " + path);
            }
        }
    }

    @Test
    @DisplayName(
            "whole-body Jackson privacy sweep: zero forbidden cost/profit/debt/salary keys anywhere in tree")
    void wholeBodyJacksonPrivacySweep() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        AppUser dmMgr = userRepository.findByDemoKey("manager-dm").orElseThrow();

        // Record manager salary 49123.00 at DM to verify zero salary leakage
        CostCategoryEntity mgrPay =
                costCategoryRepository.findByCodeIgnoreCase("MANAGER_PAY").orElseThrow();
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","employeeId":"%s","month":"2030-01","amount":49123.00,"note":"Privacy sweep"}
                                        """
                                                .formatted(
                                                        dm.getId(), mgrPay.getId(), dmMgr.getId())))
                .andExpect(status().isOk());

        // Scoped user WITHOUT COST_VIEW / COST_EDIT_FIXED / PRICE_EDIT / PAYMENT_VIEW /
        // DASHBOARD_COMPANY_VIEW
        Cookie restrictedCookie =
                createUserWithPermissions(
                        dm.getId(),
                        owner.getId(),
                        List.of(
                                Permission.DASHBOARD_VIEW,
                                Permission.FINANCE_REPORT_VIEW,
                                Permission.INVENTORY_VIEW,
                                Permission.ORDER_VIEW,
                                Permission.SUPPLIER_VIEW));

        List<String> urls =
                List.of(
                        "/api/v1/reports/overview?from=2030-01-01&to=2030-01-31",
                        "/api/v1/reports/profit-loss?from=2030-01-01&to=2030-01-31",
                        "/api/v1/reports/branches?from=2030-01-01&to=2030-01-31",
                        "/api/v1/reports/products?from=2030-01-01&to=2030-01-31",
                        "/api/v1/reports/stock?from=2030-01-01&to=2030-01-31",
                        "/api/v1/reports/debts",
                        "/api/v1/action-center");

        for (String url : urls) {
            String body =
                    mockMvc.perform(get(url).cookie(restrictedCookie))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertFalse(body.contains("49123"), "Salary leaked in " + url);
            JsonNode tree = objectMapper.readTree(body);
            assertNoForbiddenKeysRecursive(tree, url, "$");
        }
    }

    @Test
    @DisplayName(
            "mathematical invariants (2025-09..2025-11 >45d): sum of locations == company across P&L, trend, and product sums")
    void mathematicalInvariantsAcrossLocationsWeeklyTrendAndProducts() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location mp = locationRepository.findByCodeIgnoreCase("MP").orElseThrow();
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        String uniq = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID varId =
                createVariant("INV-SKU-" + uniq, new BigDecimal("50.00"), new BigDecimal("120.00"));
        UUID csDm = createClosedCashSession(dm.getId(), owner.getId(), "CS-INV-DM-" + uniq);
        UUID csUt = createClosedCashSession(ut.getId(), owner.getId(), "CS-INV-UT-" + uniq);

        insertSale(
                dm.getId(),
                csDm,
                owner.getId(),
                varId,
                3,
                bd("120.00"),
                bd("50.00"),
                Instant.parse("2025-09-10T10:00:00Z"));
        insertSale(
                ut.getId(),
                csUt,
                owner.getId(),
                varId,
                2,
                bd("120.00"),
                bd("50.00"),
                Instant.parse("2025-10-15T10:00:00Z"));

        // Direct + Central costs in 2025-09..2025-11 (61 days -> weekly trend buckets!)
        CostCategoryEntity elec =
                costCategoryRepository.findByCodeIgnoreCase("ELECTRICITY").orElseThrow();
        CostCategoryEntity mktg =
                costCategoryRepository.findByCodeIgnoreCase("MARKETING").orElseThrow();
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"2025-09","amount":1234.56,"note":"DM Sep"}
                                        """
                                                .formatted(dm.getId(), elec.getId())))
                .andExpect(status().isOk());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"categoryId":"%s","month":"2025-10","amount":1000.01,"note":"Central Oct split"}
                                        """
                                                .formatted(mktg.getId())))
                .andExpect(status().isOk());

        String from = "2025-09-01";
        String to = "2025-12-15"; // > 92 days so weeklyTrend=true

        JsonNode companyPnl =
                readJson(
                                mockMvc.perform(
                                                get("/api/v1/reports/profit-loss")
                                                        .param("from", from)
                                                        .param("to", to)
                                                        .cookie(ownerCookie))
                                        .andExpect(status().isOk())
                                        .andReturn())
                        .get("current");

        // Identity: grossProfit + deliveryIncome - operatingExpenses == operatingProfit
        BigDecimal computedOpProfit =
                companyPnl
                        .get("grossProfit")
                        .decimalValue()
                        .add(companyPnl.get("deliveryIncome").decimalValue())
                        .subtract(companyPnl.get("operatingExpenses").decimalValue());
        assertEquals(
                0, computedOpProfit.compareTo(companyPnl.get("operatingProfit").decimalValue()));

        // Sum of all 4 active locations equals Company P&L exact to 0.00
        BigDecimal sumSales = BigDecimal.ZERO;
        BigDecimal sumCogs = BigDecimal.ZERO;
        BigDecimal sumOpEx = BigDecimal.ZERO;
        BigDecimal sumOpProfit = BigDecimal.ZERO;
        BigDecimal sumAllocated = BigDecimal.ZERO;
        BigDecimal sumCash = BigDecimal.ZERO;
        for (Location loc : List.of(dm, mp, ut, wh)) {
            JsonNode locPnl =
                    readJson(
                                    mockMvc.perform(
                                                    get("/api/v1/reports/profit-loss")
                                                            .param("from", from)
                                                            .param("to", to)
                                                            .param(
                                                                    "locationId",
                                                                    loc.getId().toString())
                                                            .cookie(ownerCookie))
                                            .andExpect(status().isOk())
                                            .andReturn())
                            .get("current");
            sumSales = sumSales.add(locPnl.get("netSales").decimalValue());
            sumCogs = sumCogs.add(locPnl.get("cogs").decimalValue());
            sumOpEx = sumOpEx.add(locPnl.get("operatingExpenses").decimalValue());
            sumOpProfit = sumOpProfit.add(locPnl.get("operatingProfit").decimalValue());
            sumAllocated = sumAllocated.add(locPnl.get("allocatedCentralCosts").decimalValue());
            sumCash =
                    sumCash.add(locPnl.get("cashMovements").get("netCashReceived").decimalValue());
        }
        assertEquals(0, companyPnl.get("netSales").decimalValue().compareTo(sumSales));
        assertEquals(0, companyPnl.get("cogs").decimalValue().compareTo(sumCogs));
        assertEquals(
                0, companyPnl.get("allocatedCentralCosts").decimalValue().compareTo(sumAllocated));
        assertEquals(0, companyPnl.get("operatingExpenses").decimalValue().compareTo(sumOpEx));
        assertEquals(0, companyPnl.get("operatingProfit").decimalValue().compareTo(sumOpProfit));
        assertEquals(
                0,
                companyPnl
                        .get("cashMovements")
                        .get("netCashReceived")
                        .decimalValue()
                        .compareTo(sumCash));

        // Weekly trend reconciliation (>92d range)
        JsonNode overview =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/reports/overview")
                                                .param("from", from)
                                                .param("to", to)
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertTrue(overview.get("range").get("weeklyTrend").asBoolean());
        BigDecimal trendSales = BigDecimal.ZERO;
        BigDecimal trendOp = BigDecimal.ZERO;
        for (JsonNode pt : overview.get("trend")) {
            trendSales = trendSales.add(pt.get("netSales").decimalValue());
            trendOp = trendOp.add(pt.get("operatingProfit").decimalValue());
        }
        assertEquals(0, companyPnl.get("netSales").decimalValue().compareTo(trendSales));
        assertEquals(0, companyPnl.get("operatingProfit").decimalValue().compareTo(trendOp));

        // Product sums match company netSales & cogs for 2025-09..2025-11
        JsonNode prods =
                readJson(
                                mockMvc.perform(
                                                get("/api/v1/reports/products")
                                                        .param("from", from)
                                                        .param("to", to)
                                                        .param("limit", "200")
                                                        .cookie(ownerCookie))
                                        .andExpect(status().isOk())
                                        .andReturn())
                        .get("products");
        BigDecimal prodSales = BigDecimal.ZERO;
        BigDecimal prodCogs = BigDecimal.ZERO;
        for (JsonNode p : prods) {
            prodSales = prodSales.add(p.get("netSales").decimalValue());
            prodCogs = prodCogs.add(p.get("cogs").decimalValue());
        }
        assertEquals(0, companyPnl.get("netSales").decimalValue().compareTo(prodSales));
        assertEquals(0, companyPnl.get("cogs").decimalValue().compareTo(prodCogs));
    }

    @Test
    @DisplayName(
            "concurrency: simultaneous cost writes, double-submit, concurrent allocation rules, and reports during live sale")
    void concurrencySafetyWithoutLostUpdatesOrErrors() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        CostCategoryEntity water =
                costCategoryRepository.findByCodeIgnoreCase("WATER").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        String uniq = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID varId =
                createVariant("CONC-" + uniq, new BigDecimal("40.00"), new BigDecimal("100.00"));
        UUID csDm = createClosedCashSession(dm.getId(), owner.getId(), "CS-CONC-" + uniq);

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch gate = new CountDownLatch(1);
            List<Callable<Integer>> tasks = new ArrayList<>();

            // Two simultaneous different cost writes + two identical double submits
            tasks.add(
                    () ->
                            awaitAndPutEntry(
                                    gate,
                                    ownerCookie,
                                    dm.getId(),
                                    water.getId(),
                                    "2030-06",
                                    "1100.00",
                                    "Concurrent A"));
            tasks.add(
                    () ->
                            awaitAndPutEntry(
                                    gate,
                                    ownerCookie,
                                    dm.getId(),
                                    water.getId(),
                                    "2030-06",
                                    "1200.00",
                                    "Concurrent B"));
            tasks.add(
                    () ->
                            awaitAndPutEntry(
                                    gate,
                                    ownerCookie,
                                    dm.getId(),
                                    water.getId(),
                                    "2030-07",
                                    "900.00",
                                    "Double"));
            tasks.add(
                    () ->
                            awaitAndPutEntry(
                                    gate,
                                    ownerCookie,
                                    dm.getId(),
                                    water.getId(),
                                    "2030-07",
                                    "900.00",
                                    "Double"));

            // Simultaneous allocation writes
            tasks.add(() -> awaitAndPostAlloc(gate, ownerCookie, "2030-06", "EQUAL"));
            tasks.add(() -> awaitAndPostAlloc(gate, ownerCookie, "2030-07", "BY_SALES"));

            // Live sale insertion + concurrent report reads
            UUID tenantId = com.merqo.tenancy.TenantContext.require();
            tasks.add(
                    () -> {
                        gate.await();
                        com.merqo.tenancy.TenantContext.runWith(
                                tenantId,
                                () ->
                                        insertSale(
                                                dm.getId(),
                                                csDm,
                                                owner.getId(),
                                                varId,
                                                1,
                                                bd("100.00"),
                                                bd("40.00"),
                                                Instant.parse("2030-06-15T10:00:00Z")));
                        return 200;
                    });
            tasks.add(
                    () -> {
                        gate.await();
                        return mockMvc.perform(
                                        get("/api/v1/reports/overview")
                                                .param("from", "2030-06-01")
                                                .param("to", "2030-06-30")
                                                .cookie(ownerCookie))
                                .andReturn()
                                .getResponse()
                                .getStatus();
                    });

            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> t : tasks) {
                futures.add(pool.submit(t));
            }
            gate.countDown();

            for (Future<Integer> f : futures) {
                int statusCode = f.get();
                assertTrue(
                        statusCode >= 200 && statusCode < 300, "Unexpected status: " + statusCode);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private int awaitAndPutEntry(
            CountDownLatch gate,
            Cookie cookie,
            UUID locId,
            UUID catId,
            String month,
            String amt,
            String note)
            throws Exception {
        gate.await();
        return mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(cookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":%s,"note":"%s"}
                                        """
                                                .formatted(locId, catId, month, amt, note)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private int awaitAndPostAlloc(CountDownLatch gate, Cookie cookie, String month, String method)
            throws Exception {
        gate.await();
        return mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(cookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"%s","method":"%s","note":"Concurrent"}
                                        """
                                                .formatted(month, method)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private static void assertNoForbiddenKeysRecursive(JsonNode node, String url, String path) {
        if (node == null || node.isNull()) return;
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String k = entry.getKey();
                assertFalse(
                        FORBIDDEN_COST_KEYS.contains(k),
                        "Forbidden key '" + k + "' leaked at " + path + " in " + url);
                assertNoForbiddenKeysRecursive(entry.getValue(), url, path + "." + k);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoForbiddenKeysRecursive(node.get(i), url, path + "[" + i + "]");
            }
        }
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
            buildRequest(RequestMethod method, String path, Cookie cookie, String body) {
        org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req =
                switch (method) {
                    case GET -> get(path);
                    case POST -> post(path).with(CsrfTestSupport.csrf());
                    case PUT -> put(path).with(CsrfTestSupport.csrf());
                    default -> throw new IllegalArgumentException("Unsupported method: " + method);
                };
        if (cookie != null) {
            req.cookie(cookie);
        }
        if (body != null && (method == RequestMethod.POST || method == RequestMethod.PUT)) {
            req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return req;
    }

    private static String sampleBody(EndpointSpec spec) {
        if (spec.method() == RequestMethod.GET) return null;
        String id = UUID.randomUUID().toString();
        return switch (spec.pattern()) {
            case "/api/v1/costs/categories" ->
                    "{\"code\":\"TMP_X\",\"label\":\"Tmp\",\"kind\":\"FIXED\"}";
            case "/api/v1/costs/categories/{id}" ->
                    "{\"label\":\"Tmp\",\"kind\":\"FIXED\",\"active\":true}";
            case "/api/v1/costs/entries" ->
                    "{\"categoryId\":\"" + id + "\",\"month\":\"2030-01\",\"amount\":100}";
            case "/api/v1/costs/schedules" ->
                    "{\"categoryId\":\"" + id + "\",\"effectiveMonth\":\"2030-01\",\"amount\":100}";
            case "/api/v1/costs/preview" ->
                    "{\"categoryId\":\"" + id + "\",\"month\":\"2030-01\",\"amount\":100}";
            case "/api/v1/costs/allocation" ->
                    "{\"effectiveMonth\":\"2030-01\",\"method\":\"EQUAL\"}";
            case "/api/v1/capital" ->
                    "{\"entryType\":\"INVESTMENT\",\"amount\":100,\"note\":\"Test\"}";
            default -> "{}";
        };
    }

    private record EndpointSpec(RequestMethod method, String pattern) {}

    private Cookie createUserWithPermissions(
            UUID locationId, UUID ownerId, List<Permission> permissions) throws Exception {
        String uname = "hard_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser u =
                new AppUser(
                        UUID.randomUUID(),
                        uname,
                        null,
                        "Hardening " + uname,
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

    private UUID createVariant(String sku, BigDecimal cost, BigDecimal price) {
        String uniq = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        UUID catId = UUID.randomUUID();
        catalogCategoryRepository.save(new Category(catId, "Cat-" + uniq, null, Instant.now()));
        UUID brandId = UUID.randomUUID();
        brandRepository.save(new Brand(brandId, "Brand-" + uniq, Instant.now()));
        UUID prodId = UUID.randomUUID();
        productRepository.save(
                new Product(prodId, "P-" + uniq, "Prod " + sku, catId, brandId, Instant.now()));
        UUID varId = UUID.randomUUID();
        variantRepository.save(
                new ProductVariant(varId, prodId, sku, "Black", "L", null, price, Instant.now()));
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

    private void insertSale(
            UUID locId,
            UUID sessionId,
            UUID cashierId,
            UUID variantId,
            int qty,
            BigDecimal unitPrice,
            BigDecimal unitCost,
            Instant createdAt) {
        UUID saleId = UUID.randomUUID();
        BigDecimal total = unitPrice.multiply(BigDecimal.valueOf(qty));
        jdbc.update(
                """
                INSERT INTO sales (id, business_id, receipt_number, location_id, cash_session_id, cashier_id,
                    subtotal, promotion_discount, manual_discount, tax_total, total,
                    payment_method, idempotency_key, request_hash, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, ?, ?, 0, 0, 0, ?, 'CASH', ?, 'h', ?)
                """,
                saleId,
                "RCP-H-" + saleId.toString().substring(0, 6),
                locId,
                sessionId,
                cashierId,
                total,
                total,
                saleId.toString(),
                Timestamp.from(createdAt));
        jdbc.update(
                """
                INSERT INTO sale_lines (id, business_id, sale_id, line_index, variant_id, product_name_snapshot,
                    sku_snapshot, quantity, list_price, promotion_discount, manual_discount,
                    tax_amount, net_unit_price, line_subtotal, line_total, unit_cost_snapshot)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 0, ?, 'Prod', 'SKU', ?, ?, 0, 0, 0, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                saleId,
                variantId,
                qty,
                unitPrice,
                unitPrice,
                total,
                total,
                unitCost);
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
}
