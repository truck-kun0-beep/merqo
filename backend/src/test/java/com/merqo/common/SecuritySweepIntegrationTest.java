package com.merqo.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.web.context.HttpRequestResponseHolder;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import com.merqo.common.config.MerqoSessionProperties;
import com.merqo.common.config.SessionCookieConfiguration;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CorrelationIdFilter;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.common.web.RequestSizeLimitFilter;
import com.merqo.integration.CachedBodyHttpServletRequest;
import com.merqo.integration.IntegrationClient;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.integration.IntegrationRateAttempt;
import com.merqo.integration.IntegrationRateAttemptRepository;
import com.merqo.integration.IntegrationRateLimiter;
import com.merqo.integration.SecretCipher;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.domain.RequestSignature;
import com.merqo.pos.PinAttempt;
import com.merqo.pos.PinAttemptRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;
import com.merqo.user.LoginAttemptRepository;
import com.merqo.user.SessionSecurityContextRepository;

/**
 * Phase 9-lite Slice A security & robustness sweep tests: headers/CSP, session/cookie/timeout
 * invariants, DB-backed throttles & rate limits, generic RFC 7807 error bodies, and payload size /
 * JSON nesting depth caps.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SecuritySweepIntegrationTest.FailingProbeConfig.class)
class SecuritySweepIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private Clock clock;
    @Autowired private MerqoSessionProperties sessionProperties;
    @Autowired private SessionSecurityContextRepository sessionSecurityContextRepository;
    @Autowired private AppUserRepository userRepository;
    @Autowired private LoginAttemptRepository loginAttemptRepository;
    @Autowired private PinAttemptRepository pinAttemptRepository;
    @Autowired private IntegrationClientRepository clientRepository;

    @Autowired
    private com.merqo.tenancy.IntegrationKeyDirectoryService integrationKeyDirectoryService;

    @Autowired private IntegrationRateAttemptRepository rateAttemptRepository;
    @Autowired private SecretCipher secretCipher;
    @Autowired private LocationRepository locationRepository;

    @TestConfiguration
    @Profile("test")
    static class FailingProbeConfig {

        @Bean
        FailingProbeController failingProbeController() {
            return new FailingProbeController();
        }
    }

    @RestController
    @RequestMapping("/api/v1/test-probe")
    static class FailingProbeController {

        @GetMapping("/boom")
        public String boom() {
            throw new IllegalStateException(
                    "SELECT password_hash FROM app_users WHERE username='owner' at"
                            + " com.merqo.SecretDao.java:42");
        }

        @GetMapping("/bad-uuid")
        public String badUuid(@RequestParam UUID id) {
            return id.toString();
        }

        @GetMapping("/upload-too-big")
        public String uploadTooBig() {
            throw new MaxUploadSizeExceededException(1_048_576L);
        }
    }

    @Test
    @DisplayName(
            "1. API and integration responses emit X-Content-Type-Options, Referrer-Policy, X-Frame-Options: DENY, and CSP")
    void securityHeadersPresentOnApiAndIntegrationEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/auth/status"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(
                        header().string(
                                        "Content-Security-Policy",
                                        org.hamcrest.Matchers.allOf(
                                                org.hamcrest.Matchers.containsString(
                                                        "default-src 'self'"),
                                                org.hamcrest.Matchers.containsString(
                                                        "script-src 'self'"),
                                                org.hamcrest.Matchers.containsString(
                                                        "frame-ancestors 'none'"),
                                                org.hamcrest.Matchers.containsString(
                                                        "object-src 'none'"))));

        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        String secret = "sweep_int_sec_" + UUID.randomUUID();
        IntegrationClient client =
                clientRepository.saveAndFlush(
                        new IntegrationClient(
                                UUID.randomUUID(),
                                "Header Probe Client",
                                "mk_hdr_" + UUID.randomUUID().toString().substring(0, 8),
                                secretCipher.encrypt(secret),
                                true,
                                owner.getId(),
                                Instant.now(clock),
                                null));
        integrationKeyDirectoryService.register(
                client.getKeyId(), client.getId(), owner.getBusinessId(), Instant.now(clock));
        try {
            long ts = Instant.now(clock).getEpochSecond();
            String sig = RequestSignature.computeHex(secret, ts, "");
            mockMvc.perform(
                            get("/integration/v1/stock")
                                    .header("X-Merqo-Key", client.getKeyId())
                                    .header("X-Merqo-Timestamp", String.valueOf(ts))
                                    .header("X-Merqo-Signature", sig))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(
                            header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
                    .andExpect(header().string("X-Frame-Options", "DENY"))
                    .andExpect(
                            header().string(
                                            "Content-Security-Policy",
                                            org.hamcrest.Matchers.containsString(
                                                    "frame-ancestors 'none'")));
        } finally {
            rateAttemptRepository.deleteAll(
                    rateAttemptRepository.findAll().stream()
                            .filter(a -> client.getId().equals(a.getClientId()))
                            .toList());
            jdbcTemplate.update(
                    "DELETE FROM integration_key_directory WHERE key_id = ?", client.getKeyId());
            clientRepository.deleteById(client.getId());
        }
    }

    @Test
    @DisplayName(
            "2. Cookies carry Secure (in prod), HttpOnly, SameSite=Lax; timeouts & logout replay return 401")
    void cookiesTimeoutsAndLogoutReplay() throws Exception {
        // Secure cookie flag in prod config
        MerqoSessionProperties prodProps = new MerqoSessionProperties();
        prodProps.setSecureCookie(true);
        CookieSerializer prodSerializer =
                new SessionCookieConfiguration().cookieSerializer(prodProps);
        MockHttpServletResponse prodRes = new MockHttpServletResponse();
        prodSerializer.writeCookieValue(
                new CookieSerializer.CookieValue(
                        new MockHttpServletRequest(), prodRes, "sess-123"));
        String prodSetCookie = String.join("|", prodRes.getHeaders("Set-Cookie")).toLowerCase();
        assertTrue(prodSetCookie.contains("httponly"), prodSetCookie);
        assertTrue(prodSetCookie.contains("secure"), prodSetCookie);
        assertTrue(prodSetCookie.contains("samesite=lax"), prodSetCookie);
        assertFalse(prodSetCookie.contains("domain="), prodSetCookie);

        // Idle and absolute timeout defaults match spec (480m idle, 720m absolute)
        assertEquals(Duration.ofMinutes(480), sessionProperties.getIdleTimeout());
        assertEquals(Duration.ofMinutes(720), sessionProperties.getAbsoluteTimeout());

        // Absolute timeout (>12h) invalidates session on next loadContext
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        MockHttpServletRequest absReq = new MockHttpServletRequest();
        MockHttpSession expiredAbsSession = new MockHttpSession();
        expiredAbsSession.setAttribute(
                SessionSecurityContextRepository.SESSION_USER_ID, owner.getId().toString());
        expiredAbsSession.setAttribute(
                SessionSecurityContextRepository.SESSION_BUSINESS_ID,
                owner.getBusinessId().toString());
        expiredAbsSession.setAttribute(
                SessionSecurityContextRepository.SESSION_LOGIN_AT,
                Instant.now(clock).minus(Duration.ofHours(13)).toString());
        absReq.setSession(expiredAbsSession);
        HttpRequestResponseHolder holder =
                new HttpRequestResponseHolder(absReq, new MockHttpServletResponse());
        var ctx = sessionSecurityContextRepository.loadContext(holder);
        assertTrue(ctx.getAuthentication() == null);
        assertTrue(expiredAbsSession.isInvalid());

        // Logout invalidates PostgreSQL session; replaying the old cookie gets 401
        Cookie sessionCookie = signIn("owner");
        mockMvc.perform(get("/api/v1/auth/me").cookie(sessionCookie)).andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/auth/logout")
                                .cookie(sessionCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.UNAUTHENTICATED));
    }

    @Test
    @DisplayName(
            "3. Login throttling, PIN throttling, and integration rate limiting persist rows in PostgreSQL")
    void throttlesAndRateLimitsAreDatabaseBacked() throws Exception {
        // 3a. Login throttle writes login_attempts & locks account on 5th failure
        AppUser manager = userRepository.findByDemoKey("manager-ut").orElseThrow();
        String loginIp = "10.88.0.1";
        try {
            long loginRowsBefore = loginAttemptRepository.count();
            for (int i = 0; i < 4; i++) {
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .header("X-Forwarded-For", loginIp)
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\""
                                                        + manager.getUsername()
                                                        + "\",\"password\":\"bad-pass\"}"))
                        .andExpect(status().isUnauthorized());
            }
            mockMvc.perform(
                            post("/api/v1/auth/login")
                                    .with(CsrfTestSupport.csrf())
                                    .header("X-Forwarded-For", loginIp)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"identifier\":\""
                                                    + manager.getUsername()
                                                    + "\",\"password\":\"bad-pass\"}"))
                    .andExpect(status().isLocked())
                    .andExpect(jsonPath("$.errorCode").value(ErrorCodes.ACCOUNT_LOCKED));

            assertEquals(loginRowsBefore + 5, loginAttemptRepository.count());
            AppUser locked = userRepository.findById(manager.getId()).orElseThrow();
            assertNotNull(locked.getLockedUntil());
        } finally {
            loginAttemptRepository
                    .findForThrottleSince(manager.getUsername(), loginIp, Instant.EPOCH)
                    .forEach(loginAttemptRepository::delete);
            manager.setFailedLoginCount(0);
            manager.setLockedUntil(null);
            userRepository.save(manager);
        }

        // 3b. PIN throttle writes pin_attempts rows & locks on 5 failures
        Cookie cashierCookie = signIn("cashier");
        AppUser cashier = userRepository.findByDemoKey("cashier").orElseThrow();
        Location dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        try {
            for (int i = 0; i < 5; i++) {
                mockMvc.perform(
                                post("/api/v1/pos/approvals")
                                        .cookie(cashierCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"locationId\":\""
                                                        + dm.getId()
                                                        + "\",\"pin\":\"999999\",\"maxDiscountPercent\":10}"))
                        .andExpect(status().isUnprocessableContent())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.APPROVAL_INVALID));
            }
            List<PinAttempt> storedPins =
                    pinAttemptRepository.findByUserIdAndAttemptedAtAfterOrderByAttemptedAtDesc(
                            cashier.getId(), Instant.now(clock).minusSeconds(120));
            assertEquals(5, storedPins.size());
            assertTrue(storedPins.stream().noneMatch(PinAttempt::isSuccess));

            mockMvc.perform(
                            post("/api/v1/pos/approvals")
                                    .cookie(cashierCookie)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"locationId\":\""
                                                    + dm.getId()
                                                    + "\",\"pin\":\"999999\",\"maxDiscountPercent\":10}"))
                    .andExpect(status().isLocked())
                    .andExpect(jsonPath("$.errorCode").value(ErrorCodes.PIN_LOCKED));
        } finally {
            jdbcTemplate.update("DELETE FROM pin_attempts WHERE user_id = ?", cashier.getId());
        }

        // 3c. Integration rate limiting reads integration_rate_attempts rows across requests
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        String secret = "rate_probe_sec_" + UUID.randomUUID();
        IntegrationClient rateClient =
                clientRepository.saveAndFlush(
                        new IntegrationClient(
                                UUID.randomUUID(),
                                "Rate DB Client",
                                "mk_rate_" + UUID.randomUUID().toString().substring(0, 8),
                                secretCipher.encrypt(secret),
                                true,
                                owner.getId(),
                                Instant.now(clock),
                                null));
        integrationKeyDirectoryService.register(
                rateClient.getKeyId(),
                rateClient.getId(),
                owner.getBusinessId(),
                Instant.now(clock));
        try {
            Instant now = Instant.now(clock);
            for (int i = 0; i < IntegrationRateLimiter.LIMIT_PER_MINUTE; i++) {
                rateAttemptRepository.save(
                        new IntegrationRateAttempt(UUID.randomUUID(), rateClient.getId(), now));
            }
            assertEquals(
                    IntegrationRateLimiter.LIMIT_PER_MINUTE,
                    rateAttemptRepository.countByClientIdAndAttemptedAtGreaterThanEqual(
                            rateClient.getId(), now.minusSeconds(60)));

            long ts = now.getEpochSecond();
            String sig = RequestSignature.computeHex(secret, ts, "");
            mockMvc.perform(
                            get("/integration/v1/stock")
                                    .header("X-Merqo-Key", rateClient.getKeyId())
                                    .header("X-Merqo-Timestamp", String.valueOf(ts))
                                    .header("X-Merqo-Signature", sig))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.errorCode").value(ErrorCodes.RATE_LIMITED));
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM integration_rate_attempts WHERE client_id = ?",
                    rateClient.getId());
            jdbcTemplate.update(
                    "DELETE FROM integration_key_directory WHERE key_id = ?",
                    rateClient.getKeyId());
            clientRepository.deleteById(rateClient.getId());
        }
    }

    @Test
    @DisplayName(
            "4. Unexpected exceptions return generic RFC 7807 ProblemDetail with correlationId and zero stack/SQL/class leaks")
    void unexpectedExceptionsReturnGenericProblemDetail() throws Exception {
        Cookie ownerCookie = signIn("owner");

        MvcResult boomRes =
                mockMvc.perform(
                                get("/api/v1/test-probe/boom")
                                        .cookie(ownerCookie)
                                        .header(
                                                CorrelationIdFilter.CORRELATION_ID_HEADER,
                                                "sweep-corr-500"))
                        .andExpect(status().isInternalServerError())
                        .andExpect(
                                header().string(
                                                CorrelationIdFilter.CORRELATION_ID_HEADER,
                                                "sweep-corr-500"))
                        .andExpect(jsonPath("$.status").value(500))
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INTERNAL_ERROR))
                        .andExpect(jsonPath("$.correlationId").value("sweep-corr-500"))
                        .andReturn();

        String raw = boomRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(raw.contains("SELECT"));
        assertFalse(raw.contains("app_users"));
        assertFalse(raw.contains("SecretDao"));
        assertFalse(raw.contains(".java"));
        assertFalse(raw.contains("IllegalStateException"));
        assertFalse(raw.contains("\tat "));
        JsonNode json = objectMapper.readTree(raw);
        assertTrue(json.has("type"));
        assertTrue(json.has("title"));
        assertTrue(json.has("instance"));

        MvcResult badUuidRes =
                mockMvc.perform(
                                get("/api/v1/test-probe/bad-uuid")
                                        .param("id", "not-a-uuid")
                                        .cookie(ownerCookie))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST))
                        .andReturn();
        String badUuidRaw = badUuidRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(badUuidRaw.contains("java.util.UUID"));
        assertFalse(badUuidRaw.contains("MethodArgumentTypeMismatchException"));
    }

    @Test
    @DisplayName(
            "5. Integration body cap, CSV import size cap, JSON body cap, and deep JSON nesting reject cleanly")
    void payloadSizeLimitsAndJsonNestingRejectedSafely() throws Exception {
        Cookie ownerCookie = signIn("owner");
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();

        // 5a. Integration API rejects body > MAX_BODY_BYTES (256 KB) cleanly with 413
        String secret = "size_probe_" + UUID.randomUUID();
        IntegrationClient sizeClient =
                clientRepository.saveAndFlush(
                        new IntegrationClient(
                                UUID.randomUUID(),
                                "Size Probe Client",
                                "mk_sz_" + UUID.randomUUID().toString().substring(0, 8),
                                secretCipher.encrypt(secret),
                                true,
                                owner.getId(),
                                Instant.now(clock),
                                null));
        integrationKeyDirectoryService.register(
                sizeClient.getKeyId(),
                sizeClient.getId(),
                owner.getBusinessId(),
                Instant.now(clock));
        try {
            byte[] oversizedInt =
                    ("{\"note\":\""
                                    + "x".repeat(CachedBodyHttpServletRequest.MAX_BODY_BYTES + 2048)
                                    + "\"}")
                            .getBytes(StandardCharsets.UTF_8);
            long ts = Instant.now(clock).getEpochSecond();
            mockMvc.perform(
                            post("/integration/v1/orders")
                                    .header("X-Merqo-Key", sizeClient.getKeyId())
                                    .header("X-Merqo-Timestamp", String.valueOf(ts))
                                    .header("X-Merqo-Signature", "0".repeat(64))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(oversizedInt))
                    .andExpect(status().isContentTooLarge())
                    .andExpect(jsonPath("$.errorCode").value(ErrorCodes.PAYLOAD_TOO_LARGE));
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM integration_key_directory WHERE key_id = ?",
                    sizeClient.getKeyId());
            clientRepository.deleteById(sizeClient.getId());
        }

        // 5b. CSV import (>1 MB) returns clean 422 IMPORT_INVALID; multipart
        // MaxUploadSizeExceededException returns 413
        byte[] oversizedCsv = new byte[(1024 * 1024) + 512];
        java.util.Arrays.fill(oversizedCsv, (byte) 'a');
        MockMultipartFile bigFile =
                new MockMultipartFile("file", "huge.csv", "text/csv", oversizedCsv);
        mockMvc.perform(
                        multipart("/api/v1/catalog/import/validate")
                                .file(bigFile)
                                .cookie(ownerCookie)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.IMPORT_INVALID));

        mockMvc.perform(get("/api/v1/test-probe/upload-too-big").cookie(ownerCookie))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.PAYLOAD_TOO_LARGE));

        // 5c. Non-multipart JSON endpoint > 1 MB returns 413 PAYLOAD_TOO_LARGE cleanly
        byte[] oversizedJson =
                ("{\"identifier\":\""
                                + "z".repeat(RequestSizeLimitFilter.MAX_BODY_BYTES + 2048)
                                + "\",\"password\":\"pass\"}")
                        .getBytes(StandardCharsets.UTF_8);
        mockMvc.perform(
                        post("/api/v1/auth/login")
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(oversizedJson))
                .andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.PAYLOAD_TOO_LARGE));

        // 5d. Deeply nested JSON (> 100 levels) is rejected safely with 400 BAD_REQUEST
        String deepJson = "{\"a\":".repeat(150) + "1" + "}".repeat(150);
        mockMvc.perform(
                        post("/api/v1/auth/login")
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(deepJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.BAD_REQUEST));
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
