package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.audit.AuditAction;
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.time.BusinessTime;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.finance.domain.CostMonth;
import com.merqo.finance.persistence.CostCategoryEntity;
import com.merqo.finance.persistence.CostCategoryRepository;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;

/**
 * Integration tests for Slice B: cost categories, monthly cost grid resolution, append-only entry &
 * schedule writes, unchanged-amount no-ops, role/scope/employee-pay privacy rules, and central
 * allocation rules & previews.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CostAndAllocationIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private CostCategoryRepository categoryRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private Clock clock;

    @Test
    @DisplayName(
            "categories: owner lists 10, creates & updates custom, blocks system deactivation; manager gets 403 on write & omits employee pay")
    void categoryLifecycleAndPermissions() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Cookie managerCookie = signIn("manager-dm");
        Cookie cashierCookie = signIn("cashier");

        MvcResult ownerListRes =
                mockMvc.perform(get("/api/v1/costs/categories").cookie(ownerCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode ownerCats = readJson(ownerListRes);
        assertTrue(ownerCats.size() >= 10);

        // Manager list must omit MANAGER_PAY and STAFF_PAY
        MvcResult mgrListRes =
                mockMvc.perform(get("/api/v1/costs/categories").cookie(managerCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode mgrCats = readJson(mgrListRes);
        for (JsonNode node : mgrCats) {
            assertFalse(node.get("employeePay").asBoolean());
            String code = node.get("code").asString();
            assertFalse("MANAGER_PAY".equals(code) || "STAFF_PAY".equals(code));
        }

        // Cashier lacks COST_VIEW
        mockMvc.perform(get("/api/v1/costs/categories").cookie(cashierCookie))
                .andExpect(status().isForbidden());

        // Manager cannot create or edit categories
        String uniqueCode =
                "TEST_SEC_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        mockMvc.perform(
                        post("/api/v1/costs/categories")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"code":"%s","label":"Security Guard","kind":"FIXED"}
                                        """
                                                .formatted(uniqueCode)))
                .andExpect(status().isForbidden());

        // Owner creates custom category
        MvcResult createdRes =
                mockMvc.perform(
                                post("/api/v1/costs/categories")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"code":"%s","label":"Security Guard","kind":"VARIABLE","sortOrder":110}
                                                """
                                                        .formatted(uniqueCode)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.code").value(uniqueCode))
                        .andExpect(jsonPath("$.system").value(false))
                        .andReturn();
        UUID createdId = UUID.fromString(readJson(createdRes).get("id").asString());

        // Owner updates custom category
        mockMvc.perform(
                        put("/api/v1/costs/categories/" + createdId)
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"label":"Night Security","kind":"FIXED","active":true,"sortOrder":115}
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.label").value("Night Security"))
                .andExpect(jsonPath("$.kind").value("FIXED"));

        // System category cannot be deactivated
        CostCategoryEntity rent = categoryRepository.findByCodeIgnoreCase("RENT").orElseThrow();
        mockMvc.perform(
                        put("/api/v1/costs/categories/" + rent.getId())
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"label":"Rent","kind":"FIXED","active":false}
                                        """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COST_CATEGORY_UNKNOWN));
    }

    @Test
    @DisplayName(
            "grid resolves NONE -> SCHEDULE(unconfirmed) -> ENTRY(confirmed), no-ops on identical amount, and keeps newest-first history")
    void gridResolutionNoOpAndHistory() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();

        // Create dedicated category for deterministic grid & history testing
        String catCode = "GRID_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID catId = createCategory(ownerCookie, catCode, "Grid Test Utility", "VARIABLE");

        String m1 = "2031-01";
        String m2 = "2031-02";

        // 1. Initially NONE (0.00, unconfirmed=false)
        JsonNode initialRow = findGridRow(ownerCookie, m1, dm.getId(), catId);
        assertEquals(0, BigDecimal.ZERO.compareTo(initialRow.get("amount").decimalValue()));
        assertEquals("NONE", initialRow.get("source").asString());
        assertFalse(initialRow.get("unconfirmed").asBoolean());

        // 2. Schedule 5000.00 starting 2031-01
        mockMvc.perform(
                        post("/api/v1/costs/schedules")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","effectiveMonth":"%s","amount":5000.00,"note":"Initial plan"}
                                        """
                                                .formatted(dm.getId(), catId, m1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.unchanged").value(false))
                .andExpect(jsonPath("$.row.source").value("SCHEDULE"))
                .andExpect(jsonPath("$.row.unconfirmed").value(true))
                .andExpect(jsonPath("$.row.amount").value(5000.0));

        // 2031-02 also inherits 5000.00 as SCHEDULE (unconfirmed)
        JsonNode m2ScheduleRow = findGridRow(ownerCookie, m2, dm.getId(), catId);
        assertEquals("SCHEDULE", m2ScheduleRow.get("source").asString());
        assertTrue(m2ScheduleRow.get("unconfirmed").asBoolean());
        assertEquals(
                0, new BigDecimal("5000.00").compareTo(m2ScheduleRow.get("amount").decimalValue()));

        // Re-submitting exact same schedule amount is a no-op
        mockMvc.perform(
                        post("/api/v1/costs/schedules")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","effectiveMonth":"%s","amount":5000.00,"note":"Duplicate"}
                                        """
                                                .formatted(dm.getId(), catId, m2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.unchanged").value(true));

        // 3. Entry in 2031-01 flips source -> ENTRY and unconfirmed -> false (even if different
        // amount with note)
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":6200.00,"note":"Actual bill"}
                                        """
                                                .formatted(dm.getId(), catId, m1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unchanged").value(false))
                .andExpect(jsonPath("$.row.source").value("ENTRY"))
                .andExpect(jsonPath("$.row.unconfirmed").value(false))
                .andExpect(jsonPath("$.row.amount").value(6200.0));

        // Re-submitting 6200.00 entry is a no-op (no duplicate row, unchanged=true)
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":6200.00,"note":"Resubmit"}
                                        """
                                                .formatted(dm.getId(), catId, m1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unchanged").value(true));

        // Update entry 6200 -> 6800 (within 50%, note optional)
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":6800.00}
                                        """
                                                .formatted(dm.getId(), catId, m1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unchanged").value(false));

        // History for (dm, catId): newest first -> 6800 entry (prev 6200), 6200 entry (prev null),
        // 5000 schedule (prev null)
        MvcResult historyRes =
                mockMvc.perform(
                                get("/api/v1/costs/history")
                                        .param("locationId", dm.getId().toString())
                                        .param("categoryId", catId.toString())
                                        .cookie(ownerCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode history = readJson(historyRes);
        assertEquals(3, history.size());
        assertEquals(
                0,
                new BigDecimal("6800.00").compareTo(history.get(0).get("amount").decimalValue()));
        assertEquals(
                0,
                new BigDecimal("6200.00")
                        .compareTo(history.get(0).get("previousAmount").decimalValue()));
        assertEquals(
                0,
                new BigDecimal("6200.00").compareTo(history.get(1).get("amount").decimalValue()));
        assertTrue(history.get(1).get("previousAmount").isNull());
        assertEquals(
                0,
                new BigDecimal("5000.00").compareTo(history.get(2).get("amount").decimalValue()));
        assertEquals("SCHEDULE", history.get(2).get("writeKind").asString());
    }

    @Test
    @DisplayName(
            "permissions & notes: DM manager variable-only at DM, 404 on UT, 403 on fixed/central/old-month; owner >50% & old-month note rules; employee pay hidden")
    void permissionsNotesAndEmployeePayPrivacy() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Cookie managerCookie = signIn("manager-dm");
        Cookie cashierCookie = signIn("cashier");

        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        Location ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();

        String varCode = "MGR_VAR_" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        UUID varCatId = createCategory(ownerCookie, varCode, "Branch Misc Variable", "VARIABLE");
        CostCategoryEntity rent = categoryRepository.findByCodeIgnoreCase("RENT").orElseThrow();
        CostCategoryEntity managerPay =
                categoryRepository.findByCodeIgnoreCase("MANAGER_PAY").orElseThrow();

        CostMonth currentMonth = CostMonth.of(BusinessTime.today(clock));
        CostMonth oldMonth = currentMonth.minusMonths(2);

        // Cashier blocked from grid and writes
        mockMvc.perform(get("/api/v1/costs/grid").cookie(cashierCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(cashierCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":100.00}
                                        """
                                                .formatted(dm.getId(), varCatId, currentMonth)))
                .andExpect(status().isForbidden());

        // DM manager can edit VARIABLE at DM for current month
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1000.00}
                                        """
                                                .formatted(dm.getId(), varCatId, currentMonth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.row.amount").value(1000.0));

        // DM manager gets 404 on Uttara reads and writes
        mockMvc.perform(
                        get("/api/v1/costs/grid")
                                .param("locationId", ut.getId().toString())
                                .cookie(managerCookie))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        get("/api/v1/costs/history")
                                .param("locationId", ut.getId().toString())
                                .cookie(managerCookie))
                .andExpect(status().isNotFound());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1000.00}
                                        """
                                                .formatted(ut.getId(), varCatId, currentMonth)))
                .andExpect(status().isNotFound());

        // DM manager gets 403 on central reads & writes, FIXED writes, and old months
        mockMvc.perform(
                        get("/api/v1/costs/grid")
                                .param("centralOnly", "true")
                                .cookie(managerCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"categoryId":"%s","month":"%s","amount":1000.00}
                                        """
                                                .formatted(varCatId, currentMonth)))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1000.00}
                                        """
                                                .formatted(dm.getId(), rent.getId(), currentMonth)))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1000.00,"note":"old edit"}
                                        """
                                                .formatted(dm.getId(), varCatId, oldMonth)))
                .andExpect(status().isForbidden());

        // >50% change without note rejected; succeeds with note
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1600.00}
                                        """
                                                .formatted(dm.getId(), varCatId, currentMonth)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COST_NOTE_REQUIRED));
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":1600.00,"note":"Generator fuel spike"}
                                        """
                                                .formatted(dm.getId(), varCatId, currentMonth)))
                .andExpect(status().isOk());

        // Old month without note rejected for owner; succeeds with note
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":900.00}
                                        """
                                                .formatted(dm.getId(), varCatId, oldMonth)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.COST_NOTE_REQUIRED));
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"locationId":"%s","categoryId":"%s","month":"%s","amount":900.00,"note":"Late invoice correction"}
                                        """
                                                .formatted(dm.getId(), varCatId, oldMonth)))
                .andExpect(status().isOk());

        // Employee pay set by owner -> visible to owner, completely omitted from manager
        // grid/history & audit free text
        AppUser dmManagerUser = userRepository.findByDemoKey("manager-dm").orElseThrow();
        MvcResult empWriteRes =
                mockMvc.perform(
                                put("/api/v1/costs/entries")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"locationId":"%s","categoryId":"%s","employeeId":"%s","month":"%s","amount":42750.00,"note":"Monthly salary"}
                                                """
                                                        .formatted(
                                                                dm.getId(),
                                                                managerPay.getId(),
                                                                dmManagerUser.getId(),
                                                                "2031-04")))
                        .andExpect(status().isOk())
                        .andExpect(
                                jsonPath("$.row.employeeName").value(dmManagerUser.getFullName()))
                        .andReturn();
        assertNotNull(empWriteRes);

        // Manager grid & history never include MANAGER_PAY / STAFF_PAY or employee pay values
        String mgrGridBody =
                mockMvc.perform(
                                get("/api/v1/costs/grid")
                                        .param("month", "2031-04")
                                        .cookie(managerCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode mgrGridJson = objectMapper.readTree(mgrGridBody);
        for (JsonNode row : mgrGridJson.get("rows")) {
            assertFalse(row.get("employeePay").asBoolean());
            assertTrue(row.get("employeeId").isNull());
            assertTrue(row.get("employeeName").isNull());
        }
        assertFalse(mgrGridBody.contains("42750"));

        String mgrHistoryBody =
                mockMvc.perform(get("/api/v1/costs/history").cookie(managerCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode mgrHistoryJson = objectMapper.readTree(mgrHistoryBody);
        for (JsonNode item : mgrHistoryJson) {
            String code = item.get("categoryCode").asString();
            assertFalse("MANAGER_PAY".equals(code) || "STAFF_PAY".equals(code));
            assertTrue(item.get("employeeId").isNull());
        }
        assertFalse(mgrHistoryBody.contains("42750"));

        // Audit row for salary must never contain employee name or username in newValues
        List<AuditLog> empAudits =
                auditLogRepository.findAll().stream()
                        .filter(a -> AuditAction.COST_ENTRY_SET.name().equals(a.getAction()))
                        .filter(
                                a ->
                                        a.getNewValues() != null
                                                && "MANAGER_PAY"
                                                        .equals(
                                                                a.getNewValues()
                                                                        .get("categoryCode")))
                        .toList();
        assertFalse(empAudits.isEmpty());
        for (AuditLog audit : empAudits) {
            String raw = String.valueOf(audit.getNewValues());
            assertFalse(raw.contains(dmManagerUser.getFullName()));
            assertFalse(raw.contains(dmManagerUser.getUsername()));
        }
    }

    @Test
    @DisplayName(
            "allocation rules & preview: manager gets 403; validates custom 100%; splits central cost across eligible targets")
    void allocationRulesAndPreview() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Cookie managerCookie = signIn("manager-dm");

        // Non-owner blocked from allocation endpoints
        mockMvc.perform(get("/api/v1/costs/allocation").cookie(managerCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/costs/allocation/preview").cookie(managerCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2031-03","method":"EQUAL"}
                                        """))
                .andExpect(status().isForbidden());

        // Inspect eligible targets from overview
        JsonNode overview =
                readJson(
                        mockMvc.perform(get("/api/v1/costs/allocation").cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        JsonNode targets = overview.get("targets");
        assertTrue(targets.size() >= 2);

        // Invalid custom percent (does not sum to 100%) -> 422 ALLOCATION_INVALID
        UUID firstTarget = UUID.fromString(targets.get(0).get("id").asString());
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2031-03","method":"CUSTOM_PERCENT","shares":[{"locationId":"%s","percent":50}]}
                                        """
                                                .formatted(firstTarget)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.ALLOCATION_INVALID));

        // Build valid 100% shares across all eligible targets
        int n = targets.size();
        BigDecimal basePct =
                new BigDecimal("100.00")
                        .divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.DOWN);
        BigDecimal remainder =
                new BigDecimal("100.00").subtract(basePct.multiply(BigDecimal.valueOf(n)));
        StringBuilder sharesJson = new StringBuilder("[");
        for (int i = 0; i < n; i++) {
            UUID locId = UUID.fromString(targets.get(i).get("id").asString());
            BigDecimal pct = i == 0 ? basePct.add(remainder) : basePct;
            if (i > 0) sharesJson.append(",");
            sharesJson
                    .append("{\"locationId\":\"")
                    .append(locId)
                    .append("\",\"percent\":")
                    .append(pct.toPlainString())
                    .append("}");
        }
        sharesJson.append("]");

        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2031-03","method":"CUSTOM_PERCENT","shares":%s,"note":"Q1 split"}
                                        """
                                                .formatted(sharesJson)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.method").value("CUSTOM_PERCENT"));

        // Set a central cost of 10000.00 in 2031-03 and verify preview splits to exact total
        CostCategoryEntity marketing =
                categoryRepository.findByCodeIgnoreCase("MARKETING").orElseThrow();
        mockMvc.perform(
                        put("/api/v1/costs/entries")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"categoryId":"%s","month":"2031-03","amount":10000.00,"note":"Central campaign"}
                                        """
                                                .formatted(marketing.getId())))
                .andExpect(status().isOk());

        JsonNode preview =
                readJson(
                        mockMvc.perform(
                                        get("/api/v1/costs/allocation/preview")
                                                .param("month", "2031-03")
                                                .cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals("CUSTOM_PERCENT", preview.get("method").asString());
        BigDecimal allocatedSum = BigDecimal.ZERO;
        for (JsonNode row : preview.get("allocations")) {
            allocatedSum = allocatedSum.add(row.get("amount").decimalValue());
        }
        assertEquals(0, preview.get("centralTotal").decimalValue().compareTo(allocatedSum));
    }

    @Test
    @DisplayName(
            "allocation HTTP payloads from UI (EQUAL, BY_SALES, CUSTOM_PERCENT) succeed and unreadable bodies return safe field errors[] without echoing values")
    void allocationScreenBodiesAndUnreadableErrors() throws Exception {
        Cookie ownerCookie = signIn("owner");

        JsonNode overview =
                readJson(
                        mockMvc.perform(get("/api/v1/costs/allocation").cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        JsonNode targets = overview.get("targets");
        assertTrue(targets.size() >= 2);

        // 1. Exact screen body for EQUAL
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2026-12","method":"EQUAL","shares":[]}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.effectiveMonth").value("2026-12"))
                .andExpect(jsonPath("$.method").value("EQUAL"));

        // 2. Exact screen body for BY_SALES
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2026-12","method":"BY_SALES","shares":[]}
                                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.effectiveMonth").value("2026-12"))
                .andExpect(jsonPath("$.method").value("BY_SALES"));

        // 3. Exact screen body for CUSTOM_PERCENT summing to 100
        int n = targets.size();
        BigDecimal basePct =
                new BigDecimal("100.00")
                        .divide(BigDecimal.valueOf(n), 2, java.math.RoundingMode.DOWN);
        BigDecimal remainder =
                new BigDecimal("100.00").subtract(basePct.multiply(BigDecimal.valueOf(n)));
        StringBuilder sharesJson = new StringBuilder("[");
        for (int i = 0; i < n; i++) {
            UUID locId = UUID.fromString(targets.get(i).get("id").asString());
            BigDecimal pct = i == 0 ? basePct.add(remainder) : basePct;
            if (i > 0) sharesJson.append(",");
            sharesJson
                    .append("{\"locationId\":\"")
                    .append(locId)
                    .append("\",\"percent\":")
                    .append(pct.toPlainString())
                    .append("}");
        }
        sharesJson.append("]");
        mockMvc.perform(
                        post("/api/v1/costs/allocation")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"effectiveMonth":"2026-12","method":"CUSTOM_PERCENT","shares":%s}
                                        """
                                                .formatted(sharesJson)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.effectiveMonth").value("2026-12"))
                .andExpect(jsonPath("$.method").value("CUSTOM_PERCENT"));

        // 4. Unreadable enum value: keeps BAD_REQUEST, names field & expected values, never echoes
        // input
        String badEnumRaw =
                mockMvc.perform(
                                post("/api/v1/costs/allocation")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"effectiveMonth":"2026-12","method":"SECRET_BAD_METHOD","shares":[]}
                                                """))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode badEnumJson = objectMapper.readTree(badEnumRaw);
        assertEquals(1, badEnumJson.get("errors").size());
        assertTrue(
                badEnumJson.get("errors").get(0).asString().startsWith("method: expected one of "));
        assertFalse(badEnumRaw.contains("SECRET_BAD_METHOD"));
        assertFalse(badEnumRaw.contains("InvalidFormatException"));

        // 5. Unreadable month field type -> safe effectiveMonth month hint
        String badMonthRaw =
                mockMvc.perform(
                                post("/api/v1/costs/allocation")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"effectiveMonth":["SECRET_MONTH_VAL"],"method":"EQUAL"}
                                                """))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode badMonthJson = objectMapper.readTree(badMonthRaw);
        assertEquals(
                "effectiveMonth: expected a month like 2026-12",
                badMonthJson.get("errors").get(0).asString());
        assertFalse(badMonthRaw.contains("SECRET_MONTH_VAL"));

        // 6. Unreadable nested share field -> shares[0].locationId
        String badShareRaw =
                mockMvc.perform(
                                post("/api/v1/costs/allocation")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"effectiveMonth":"2026-12","method":"CUSTOM_PERCENT","shares":[{"locationId":"SECRET_UUID_VAL","percent":100}]}
                                                """))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode badShareJson = objectMapper.readTree(badShareRaw);
        assertEquals(
                "shares[0].locationId: expected a UUID",
                badShareJson.get("errors").get(0).asString());
        assertFalse(badShareRaw.contains("SECRET_UUID_VAL"));

        // 7. Unreadable LocalDate in cost preview -> from: expected a date like 2026-12-31
        CostCategoryEntity elec =
                categoryRepository.findByCodeIgnoreCase("ELECTRICITY").orElseThrow();
        String badDateRaw =
                mockMvc.perform(
                                post("/api/v1/costs/preview")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"from":"SECRET_DATE_VAL","to":"2026-12-31","categoryId":"%s","month":"2026-12","amount":100}
                                                """
                                                        .formatted(elec.getId())))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode badDateJson = objectMapper.readTree(badDateRaw);
        assertEquals(
                "from: expected a date like 2026-12-31",
                badDateJson.get("errors").get(0).asString());
        assertFalse(badDateRaw.contains("SECRET_DATE_VAL"));

        // 8. Malformed JSON -> safe syntax hint
        String malformedRaw =
                mockMvc.perform(
                                post("/api/v1/costs/allocation")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{broken_secret_token"))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode malformedJson = objectMapper.readTree(malformedRaw);
        assertEquals("malformed JSON syntax", malformedJson.get("errors").get(0).asString());
        assertFalse(malformedRaw.contains("broken_secret_token"));
    }

    private UUID createCategory(Cookie ownerCookie, String code, String label, String kind)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/costs/categories")
                                        .cookie(ownerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {"code":"%s","label":"%s","kind":"%s"}
                                                """
                                                        .formatted(code, label, kind)))
                        .andExpect(status().isCreated())
                        .andReturn();
        return UUID.fromString(readJson(res).get("id").asString());
    }

    private JsonNode findGridRow(Cookie cookie, String month, UUID locationId, UUID categoryId)
            throws Exception {
        MvcResult res =
                mockMvc.perform(
                                get("/api/v1/costs/grid")
                                        .param("month", month)
                                        .param("locationId", locationId.toString())
                                        .cookie(cookie))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode root = readJson(res);
        for (JsonNode row : root.get("rows")) {
            if (categoryId.toString().equals(row.get("categoryId").asString())) {
                return row;
            }
        }
        throw new AssertionError("Category row not found in grid: " + categoryId);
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
