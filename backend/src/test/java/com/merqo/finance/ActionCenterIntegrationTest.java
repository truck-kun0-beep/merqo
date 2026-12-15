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
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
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
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.domain.policy.InsightRule;
import com.merqo.finance.domain.policy.InsightType;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Integration tests for Slice E: all 15 Action Center rules (positive triggers, cost-gating &
 * privacy stripping, location scoping, severity order, cap of 20/type, and settings thresholds).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ActionCenterIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private List<InsightRule> registeredRules;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private LocationRepository locationRepository;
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
    @Autowired private Clock clock;

    @Test
    @DisplayName(
            "all 15 InsightRule beans trigger, order HIGH->MEDIUM->LOW, obey settings, cap 20/type, and hide cost-gated items")
    void allFifteenRulesScopingCapThresholdAndPrivacy() throws Exception {
        // 0. All 15 InsightType rules registered as Spring beans
        Set<InsightType> registeredTypes = EnumSet.noneOf(InsightType.class);
        for (InsightRule r : registeredRules) {
            registeredTypes.add(r.type());
        }
        assertEquals(15, registeredTypes.size());

        Cookie ownerCookie = signIn("owner");
        Cookie managerDmCookie = signIn("manager-dm");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        Location wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        String uniq = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        Instant now = BusinessTime.now(clock);
        LocalDate today = BusinessTime.today(clock);

        // 1. BELOW_COST_PRICE + RESTOCK_NOW + DEAD_STOCK at DM
        UUID lowVar =
                createVariant("AC-LOW-" + uniq, new BigDecimal("200.00"), new BigDecimal("150.00"));
        jdbc.update(
                """
                INSERT INTO inventory_balances (id, business_id, location_id, variant_id, on_hand, in_inspection)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 2, 0)
                """,
                UUID.randomUUID(),
                dm.getId(),
                lowVar);

        UUID deadVar =
                createVariant("AC-DEAD-" + uniq, new BigDecimal("80.00"), new BigDecimal("200.00"));
        jdbc.update(
                """
                INSERT INTO inventory_balances (id, business_id, location_id, variant_id, on_hand, in_inspection)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 12, 0)
                """,
                UUID.randomUUID(),
                dm.getId(),
                deadVar);
        jdbc.update(
                """
                INSERT INTO stock_movements (id, business_id, location_id, variant_id, movement_type,
                    quantity_delta, on_hand_after, unit_cost, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'OPENING_BALANCE', 12, 12, 80.00, ?, ?)
                """,
                UUID.randomUUID(),
                dm.getId(),
                deadVar,
                owner.getId(),
                Timestamp.from(now.minus(90, ChronoUnit.DAYS)));

        // 2. MARGIN_DROPPING: current 10 days margin lower than previous 10 days on 6+ units
        UUID marginVar =
                createVariant("AC-MRG-" + uniq, new BigDecimal("100.00"), new BigDecimal("200.00"));
        UUID csDm = createClosedCashSession(dm.getId(), owner.getId(), "CS-AC-" + uniq);
        Instant prevPeriodTs = now.minus(40, ChronoUnit.DAYS);
        Instant curPeriodTs = now.minus(5, ChronoUnit.DAYS);
        insertSimpleSale(
                dm.getId(),
                csDm,
                owner.getId(),
                marginVar,
                6,
                bd("200.00"),
                bd("100.00"),
                prevPeriodTs);
        insertSimpleSale(
                dm.getId(),
                csDm,
                owner.getId(),
                marginVar,
                6,
                bd("115.00"),
                bd("100.00"),
                curPeriodTs);

        // 3. WEAK_BRANCH (negative operating profit at UT via shrinkage vs positive at DM)
        UUID profitVar =
                createVariant(
                        "AC-PROFIT-" + uniq, new BigDecimal("80.00"), new BigDecimal("500.00"));
        insertSimpleSale(
                dm.getId(),
                csDm,
                owner.getId(),
                profitVar,
                10,
                bd("500.00"),
                bd("80.00"),
                curPeriodTs);
        jdbc.update(
                """
                INSERT INTO stock_movements (id, business_id, location_id, variant_id, movement_type,
                    quantity_delta, on_hand_after, unit_cost, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'ADJUSTMENT_OUT', -5, 0, 100.00, ?, ?)
                """,
                UUID.randomUUID(),
                ut.getId(),
                marginVar,
                owner.getId(),
                Timestamp.from(curPeriodTs));

        // 4. SUPPLIER_PRICE_RISE + SUPPLIER_OVERDUE + 22 PO_AWAITING_APPROVAL (cap 20 test)
        UUID supId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO suppliers (id, business_id, name, payment_terms_days, created_by)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 15, ?)
                """,
                supId,
                "AC Supplier " + uniq,
                owner.getId());
        jdbc.update(
                """
                INSERT INTO supplier_ledger_entries (id, business_id, entry_number, supplier_id, entry_type,
                    amount, entry_date, created_by)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'PURCHASE', 5000.00, ?, ?)
                """,
                UUID.randomUUID(),
                "SLE-AC-" + uniq,
                supId,
                Date.valueOf(today.minusDays(45)),
                owner.getId());

        UUID poApproved =
                insertPo(
                        supId,
                        wh.getId(),
                        "RECEIVED",
                        "PO-RCV-" + uniq,
                        owner.getId(),
                        now.minus(20, ChronoUnit.DAYS));
        UUID poLineId = insertPoLine(poApproved, lowVar, 10, bd("100.00"));
        UUID gr1 =
                insertGr(
                        "GR-1-" + uniq,
                        poApproved,
                        supId,
                        wh.getId(),
                        bd("1000.00"),
                        owner.getId(),
                        now.minus(15, ChronoUnit.DAYS));
        insertGrLine(gr1, poLineId, lowVar, "AC-LOW-" + uniq, 10, bd("100.00"));
        UUID gr2 =
                insertGr(
                        "GR-2-" + uniq,
                        poApproved,
                        supId,
                        wh.getId(),
                        bd("1500.00"),
                        owner.getId(),
                        now.minus(2, ChronoUnit.DAYS));
        insertGrLine(gr2, poLineId, lowVar, "AC-LOW-" + uniq, 10, bd("150.00"));

        for (int i = 0; i < 22; i++) {
            UUID draftPo =
                    insertPo(
                            supId,
                            dm.getId(),
                            "DRAFT",
                            "PO-DR-" + uniq + "-" + i,
                            owner.getId(),
                            now.minus(1, ChronoUnit.HOURS));
            insertPoLine(draftPo, lowVar, 5, bd("150.00"));
        }

        // 5. ORDER_FOLLOW_UP, HIGH_REFUSAL_RISK, COD_GAP, PAYMENT_OVERDUE, SHIPPING_EXCEPTION,
        // REFUND_DUE, UNUSUAL_ADJUSTMENT
        String phone = "+88017" + String.format("%08d", Math.abs(uniq.hashCode()) % 100000000);
        // 3 prior refused orders on same phone for HIGH_REFUSAL_RISK
        for (int i = 0; i < 3; i++) {
            insertOrder(
                    "ORD-REF-" + uniq + "-" + i,
                    wh.getId(),
                    "REFUSED",
                    phone,
                    owner.getId(),
                    now.minus(10, ChronoUnit.DAYS));
        }
        // Pending order 30 hours old with same phone -> ORDER_FOLLOW_UP + HIGH_REFUSAL_RISK
        insertOrder(
                "ORD-FU-" + uniq,
                dm.getId(),
                "PENDING_CONFIRMATION",
                phone,
                owner.getId(),
                now.minus(30, ChronoUnit.HOURS));

        // Delivered WH order with COD collection 10 days old (COD_GAP, <= expected 560)
        // + verified advance covering refund due (REFUND_DUE)
        UUID ordCod = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO orders (id, business_id, order_number, channel, status, location_id, customer_name,
                    phone_raw, phone_normalized, address, subtotal, discount_total, shipping_fee,
                    total, payment_mode, advance_amount, cod_amount, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'ONLINE', 'DELIVERED', ?, 'Cust', '+8801811111111', '+8801811111111',
                    'Dhaka', 800, 0, 60, 860, 'ADVANCE_COD', 300, 560, ?, ?)
                """,
                ordCod,
                "ORD-COD-" + uniq,
                wh.getId(),
                owner.getId(),
                Timestamp.from(now.minus(12, ChronoUnit.DAYS)));
        jdbc.update(
                """
                INSERT INTO cod_collections (id, business_id, order_id, courier, amount, collected_on, recorded_by)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'PATHAO', 560.00, ?, ?)
                """,
                UUID.randomUUID(),
                ordCod,
                Date.valueOf(today.minusDays(10)),
                owner.getId());
        UUID verPayId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO order_payments (id, business_id, payment_number, order_id, method, amount, source, recorded_by, recorded_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'BKASH', 300.00, 'STAFF_ENTERED', ?, ?)
                """,
                verPayId,
                "PAY-VER-" + uniq,
                ordCod,
                owner.getId(),
                Timestamp.from(now.minus(12, ChronoUnit.DAYS)));
        jdbc.update(
                """
                INSERT INTO payment_decisions (id, business_id, payment_id, decision, decided_by, decider_kind, decided_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'VERIFIED', ?, 'OWNER', ?)
                """,
                UUID.randomUUID(),
                verPayId,
                owner.getId(),
                Timestamp.from(now.minus(11, ChronoUnit.DAYS)));
        jdbc.update(
                """
                INSERT INTO refund_requests (id, business_id, refund_number, order_id, amount, reason, requested_by, requested_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 200.00, 'CUSTOMER_REQUEST', ?, ?)
                """,
                UUID.randomUUID(),
                "RFD-AC-" + uniq,
                ordCod,
                owner.getId(),
                Timestamp.from(now.minus(5, ChronoUnit.HOURS)));

        // Unverified WH order payment 40h old (PAYMENT_OVERDUE)
        UUID ordPayOverdue =
                insertOrder(
                        "ORD-PAY-" + uniq,
                        wh.getId(),
                        "PENDING_CONFIRMATION",
                        "+8801822222222",
                        owner.getId(),
                        now.minus(40, ChronoUnit.HOURS));
        jdbc.update(
                """
                INSERT INTO order_payments (id, business_id, payment_number, order_id, method, amount, source, recorded_by, recorded_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'BKASH', 300.00, 'WEBSITE_CLAIM', ?, ?)
                """,
                UUID.randomUUID(),
                "PAY-AC-" + uniq,
                ordPayOverdue,
                owner.getId(),
                Timestamp.from(now.minus(40, ChronoUnit.HOURS)));

        // SHIPPING_EXCEPTION at UT (out of scope for manager-dm!)
        UUID ordShipUt =
                insertOrder(
                        "ORD-SHP-UT-" + uniq,
                        ut.getId(),
                        "SHIPPED",
                        "+8801911111111",
                        owner.getId(),
                        now.minus(8, ChronoUnit.DAYS));
        UUID shpUt = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO shipments (id, business_id, shipment_number, order_id, courier, source, consignment_id,
                    recipient_name, recipient_phone, recipient_address, cod_amount, booked_by, booked_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'PATHAO', 'API', ?, 'Cust', '01911111111', 'Uttara', 500, ?, ?)
                """,
                shpUt,
                "SHP-UT-" + uniq,
                ordShipUt,
                "CON-UT-" + uniq,
                owner.getId(),
                Timestamp.from(now.minus(8, ChronoUnit.DAYS)));
        jdbc.update(
                """
                INSERT INTO shipment_events (id, business_id, shipment_id, status, raw_status, source, occurred_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'DELIVERY_FAILED', 'delivery failed', 'COURIER_POLL', ?)
                """,
                UUID.randomUUID(),
                shpUt,
                Timestamp.from(now.minus(2, ChronoUnit.DAYS)));

        // UNUSUAL_ADJUSTMENT at DM
        jdbc.update(
                """
                INSERT INTO stock_adjustments (id, business_id, number, location_id, reason, is_flagged, total_value_at_cost, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'DAMAGED', TRUE, 7500.00, ?, ?)
                """,
                UUID.randomUUID(),
                "ADJ-AC-" + uniq,
                dm.getId(),
                owner.getId(),
                Timestamp.from(now.minus(2, ChronoUnit.HOURS)));

        // Evaluate Owner Action Center
        JsonNode ownerAc =
                readJson(
                        mockMvc.perform(get("/api/v1/action-center").cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        Set<InsightType> seenTypes = EnumSet.noneOf(InsightType.class);
        int lastSevRank = -1;
        for (JsonNode item : ownerAc.get("items")) {
            seenTypes.add(InsightType.valueOf(item.get("type").asString()));
            int rank = severityRank(item.get("severity").asString());
            assertTrue(rank >= lastSevRank, "Items must be ordered HIGH -> MEDIUM -> LOW");
            lastSevRank = rank;
            assertFalse(item.get("targetRoute").asString().isBlank());
        }
        assertEquals(
                15,
                seenTypes.size(),
                "Expected all 15 insight types to trigger; saw: " + seenTypes);

        // Cap of 20 per type
        JsonNode poAc =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/action-center")
                                                .param("type", "PO_AWAITING_APPROVAL")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals(20, poAc.get("items").size());

        // Scoping: manager-dm gets 404 on UT and never sees UT shipments or UT weak branch
        mockMvc.perform(
                        get("/api/v1/action-center")
                                .param("locationId", ut.getId().toString())
                                .cookie(managerDmCookie))
                .andExpect(status().isNotFound());
        String dmAcBody =
                mockMvc.perform(get("/api/v1/action-center").cookie(managerDmCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(dmAcBody.contains("SHP-UT-" + uniq));

        // Privacy: staff with INVENTORY_VIEW + ORDER_VIEW + SUPPLIER_VIEW WITHOUT COST_VIEW /
        // PRICE_EDIT
        // never receives cost-gated types and never sees cost values in UNUSUAL_ADJUSTMENT /
        // DEAD_STOCK
        Cookie noCostCookie =
                createNoCostUserAndLogin(
                        dm.getId(),
                        owner.getId(),
                        List.of(
                                Permission.INVENTORY_VIEW,
                                Permission.ORDER_VIEW,
                                Permission.SUPPLIER_VIEW));
        JsonNode noCostAc =
                readJson(
                        mockMvc.perform(get("/api/v1/action-center").cookie(noCostCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        for (JsonNode item : noCostAc.get("items")) {
            InsightType t = InsightType.valueOf(item.get("type").asString());
            assertFalse(
                    t == InsightType.MARGIN_DROPPING
                            || t == InsightType.SUPPLIER_PRICE_RISE
                            || t == InsightType.WEAK_BRANCH
                            || t == InsightType.BELOW_COST_PRICE,
                    "Cost-gated type leaked without COST_VIEW: " + t);
            if (t == InsightType.UNUSUAL_ADJUSTMENT) {
                assertFalse(item.get("detail").asString().contains("7500"));
            }
            if (t == InsightType.DEAD_STOCK) {
                assertFalse(item.get("detail").asString().contains("tied up at cost"));
            }
        }

        // Settings threshold live change: raise threshold.unconfirmed_order_hours to 72 -> clears
        // 30h ORD-FU
        mockMvc.perform(
                        put("/api/v1/settings")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"values":{"threshold.unconfirmed_order_hours":"72"}}
                                        """))
                .andExpect(status().isOk());
        String afterSettingAc =
                mockMvc.perform(
                                get("/api/v1/action-center")
                                        .param("type", "ORDER_FOLLOW_UP")
                                        .cookie(ownerCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(afterSettingAc.contains("ORD-FU-" + uniq));

        // Restore default threshold
        mockMvc.perform(
                        put("/api/v1/settings")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"values":{"threshold.unconfirmed_order_hours":"24"}}
                                        """))
                .andExpect(status().isOk());
    }

    private static int severityRank(String s) {
        return switch (s) {
            case "HIGH" -> 0;
            case "MEDIUM" -> 1;
            case "LOW" -> 2;
            default -> 9;
        };
    }

    private Cookie createNoCostUserAndLogin(UUID locId, UUID ownerId, List<Permission> perms)
            throws Exception {
        String uname = "ac_nocost_" + UUID.randomUUID().toString().substring(0, 6);
        AppUser u =
                new AppUser(
                        UUID.randomUUID(),
                        uname,
                        null,
                        "AC No Cost",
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
                        locId,
                        AssignmentType.STAFF,
                        ownerId,
                        Instant.now()));
        for (Permission p : perms) {
            overrideRepository.save(
                    new UserPermissionOverride(
                            UUID.randomUUID(),
                            u.getId(),
                            p.name(),
                            OverrideEffect.ALLOW,
                            p.isLocationScoped() ? locId : null,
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
                new ProductVariant(varId, prodId, sku, "Red", "M", null, price, Instant.now()));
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

    private void insertSimpleSale(
            UUID locId,
            UUID sessionId,
            UUID cashierId,
            UUID variantId,
            int qty,
            BigDecimal unitNetPrice,
            BigDecimal unitCost,
            Instant createdAt) {
        UUID saleId = UUID.randomUUID();
        BigDecimal total = unitNetPrice.multiply(BigDecimal.valueOf(qty));
        jdbc.update(
                """
                INSERT INTO sales (id, business_id, receipt_number, location_id, cash_session_id, cashier_id,
                    subtotal, promotion_discount, manual_discount, tax_total, total,
                    payment_method, idempotency_key, request_hash, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, ?, ?, 0, 0, 0, ?, 'CASH', ?, 'h', ?)
                """,
                saleId,
                "RCP-AC-" + saleId.toString().substring(0, 6),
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
                unitNetPrice,
                unitNetPrice,
                total,
                total,
                unitCost);
    }

    private UUID insertPo(
            UUID supplierId,
            UUID destLocId,
            String status,
            String num,
            UUID userId,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO purchase_orders (id, business_id, po_number, supplier_id, destination_location_id,
                    status, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, ?, ?, ?)
                """,
                id,
                num,
                supplierId,
                destLocId,
                status,
                userId,
                Timestamp.from(createdAt));
        return id;
    }

    private UUID insertPoLine(UUID poId, UUID variantId, int qty, BigDecimal cost) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO purchase_order_lines (id, business_id, purchase_order_id, variant_id,
                    product_name_snapshot, sku_snapshot, quantity_ordered, unit_cost)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, 'Prod', 'SKU', ?, ?)
                """,
                id,
                poId,
                variantId,
                qty,
                cost);
        return id;
    }

    private UUID insertGr(
            String num,
            UUID poId,
            UUID supId,
            UUID locId,
            BigDecimal totalVal,
            UUID userId,
            Instant receivedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO goods_receipts (id, business_id, receipt_number, purchase_order_id, supplier_id,
                    location_id, received_by, received_at, idempotency_key, request_hash, total_value)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, ?, ?, ?, ?, 'h', ?)
                """,
                id,
                num,
                poId,
                supId,
                locId,
                userId,
                Timestamp.from(receivedAt),
                id.toString(),
                totalVal);
        return id;
    }

    private void insertGrLine(
            UUID grId, UUID poLineId, UUID variantId, String sku, int qty, BigDecimal unitCost) {
        jdbc.update(
                """
                INSERT INTO goods_receipt_lines (id, business_id, goods_receipt_id, purchase_order_line_id,
                    variant_id, product_name_snapshot, sku_snapshot, quantity, unit_cost, po_unit_cost)
                VALUES (?, current_setting('app.business_id')::uuid, ?, ?, ?, 'Prod', ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                grId,
                poLineId,
                variantId,
                sku,
                qty,
                unitCost,
                unitCost);
    }

    private UUID insertOrder(
            String num,
            UUID locId,
            String status,
            String phoneNorm,
            UUID userId,
            Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO orders (id, business_id, order_number, channel, status, location_id, customer_name,
                    phone_raw, phone_normalized, address, subtotal, discount_total, shipping_fee,
                    total, payment_mode, advance_amount, cod_amount, created_by, created_at)
                VALUES (?, current_setting('app.business_id')::uuid, ?, 'ONLINE', ?, ?, 'Cust', ?, ?, 'Dhaka', 500, 0, 60, 560, 'COD', 0, 560, ?, ?)
                """,
                id,
                num,
                status,
                locId,
                phoneNorm,
                phoneNorm,
                userId,
                Timestamp.from(createdAt));
        return id;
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
