package com.merqo.finance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;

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

/** Integration tests for Slice B: owner-only capital investment and withdrawal tracking. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CapitalIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private AuditLogRepository auditLogRepository;
    @Autowired private Clock clock;

    @Test
    @DisplayName(
            "capital: owner-only access, validates amount > 0 & note, sets Dhaka today date, and audits")
    void capitalPermissionsValidationAndLedger() throws Exception {
        Cookie ownerCookie = signIn("owner");
        Cookie managerCookie = signIn("manager-dm");
        Cookie cashierCookie = signIn("cashier");

        // Non-owners blocked
        mockMvc.perform(get("/api/v1/capital").cookie(managerCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/capital").cookie(cashierCookie))
                .andExpect(status().isForbidden());
        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(managerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"entryType":"INVESTMENT","amount":1000,"note":"Unauthorized"}
                                        """))
                .andExpect(status().isForbidden());

        // Zero/negative amount or blank note rejected
        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"entryType":"INVESTMENT","amount":0,"note":"Zero capital"}
                                        """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.CAPITAL_ENTRY_INVALID));

        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"entryType":"INVESTMENT","amount":5000,"note":"   "}
                                        """))
                .andExpect(status().isBadRequest());

        String expectedDate = BusinessTime.today(clock).toString();
        String investNote = "Seed capital " + System.nanoTime();
        String drawNote = "Owner draw " + System.nanoTime();

        MvcResult beforeRes =
                mockMvc.perform(get("/api/v1/capital").cookie(ownerCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode before = readJson(beforeRes);
        BigDecimal startInvested = before.get("totalInvestment").decimalValue();
        BigDecimal startWithdrawn = before.get("totalWithdrawal").decimalValue();

        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"entryType":"INVESTMENT","amount":500000.00,"note":"%s"}
                                        """
                                                .formatted(investNote)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryDate").value(expectedDate))
                .andExpect(jsonPath("$.entryType").value("INVESTMENT"));

        mockMvc.perform(
                        post("/api/v1/capital")
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {"entryType":"WITHDRAWAL","amount":75000.00,"note":"%s"}
                                        """
                                                .formatted(drawNote)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entryDate").value(expectedDate))
                .andExpect(jsonPath("$.entryType").value("WITHDRAWAL"));

        JsonNode after =
                readJson(
                        mockMvc.perform(get("/api/v1/capital").cookie(ownerCookie))
                                .andExpect(status().isOk())
                                .andReturn());
        assertEquals(
                0,
                startInvested
                        .add(new BigDecimal("500000.00"))
                        .compareTo(after.get("totalInvestment").decimalValue()));
        assertEquals(
                0,
                startWithdrawn
                        .add(new BigDecimal("75000.00"))
                        .compareTo(after.get("totalWithdrawal").decimalValue()));
        assertEquals(
                0,
                after.get("totalInvestment")
                        .decimalValue()
                        .subtract(after.get("totalWithdrawal").decimalValue())
                        .compareTo(after.get("netCapital").decimalValue()));

        List<AuditLog> audits =
                auditLogRepository.findAll().stream()
                        .filter(
                                a ->
                                        AuditAction.CAPITAL_ENTRY_RECORDED
                                                .name()
                                                .equals(a.getAction()))
                        .filter(
                                a ->
                                        a.getNewValues() != null
                                                && investNote.equals(a.getNewValues().get("note")))
                        .toList();
        assertFalse(audits.isEmpty());
        assertEquals(
                0,
                new BigDecimal("500000.00")
                        .compareTo(
                                new BigDecimal(
                                        String.valueOf(
                                                audits.get(0).getNewValues().get("amount")))));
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
