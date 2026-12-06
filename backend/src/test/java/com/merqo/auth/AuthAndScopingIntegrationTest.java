package com.merqo.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.LocationAssignmentRepository;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.location.LocationRepository;
import com.merqo.user.AppUser;
import com.merqo.user.AppUserRepository;
import com.merqo.user.LoginAttemptRepository;

/**
 * The integration test of the login and the scoping rules.
 *
 * <p>This test runs the real application against the real PostgreSQL database {@code merqo_test},
 * with the real security filter chain and the real demo seed. It proves the three rules that the
 * whole access model rests on:
 *
 * <ol>
 *   <li>A request without a session is refused with 401.
 *   <li>A request that changes something without the CSRF token is refused with 403.
 *   <li>A manager only ever sees the locations of their own branches, and a location outside that
 *       scope is answered with 404, not with 403, so the caller cannot even learn that it exists.
 * </ol>
 *
 * <p><b>The session travels in a cookie.</b> Spring Session keeps the session in PostgreSQL and
 * writes only the session id into the {@code MERQO_SESSION} cookie, so a second request has to
 * carry that cookie. The servlet session of the first request is not the session of the second one,
 * which is exactly what a browser does not do.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AuthAndScopingIntegrationTest {

    /** The name of the cookie that holds the session id. */
    private static final String SESSION_COOKIE = "MERQO_SESSION";

    /** The demo account whose wrong password the suite tries to sign in with. */
    private static final String DEMO_MANAGER = "demo.manager.dm";

    @Autowired private MockMvc mockMvc;

    @Autowired private AppUserRepository userRepository;

    @Autowired private LocationRepository locationRepository;

    @Autowired private LocationAssignmentRepository assignmentRepository;

    @Autowired private LoginAttemptRepository attemptRepository;

    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void clearTheThrottleStateOfTheDemoManager() {
        // A sign in with the wrong password counts against the account, and five of them lock it.
        // The counter and the lock are cleared before every test, so the suite always starts from
        // the same state and the answer is the same as on a fresh database. The failed attempts are
        // removed as well, because the throttle counts the rows of the last fifteen minutes and not
        // only the counter of the account.
        AppUser manager = userRepository.findByUsernameIgnoreCase(DEMO_MANAGER).orElseThrow();
        manager.setFailedLoginCount(0);
        manager.setLockedUntil(null);
        userRepository.save(manager);

        attemptRepository
                .findByIdentifierSince(DEMO_MANAGER, Instant.EPOCH)
                .forEach(attemptRepository::delete);
    }

    @Test
    @DisplayName("a request without a session is refused with 401")
    void anonymousRequestIsRefused() throws Exception {
        mockMvc.perform(get("/api/v1/locations"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHENTICATED"));
    }

    @Test
    @DisplayName("the demo accounts are public, so the login page can show them")
    void demoAccountsArePublic() throws Exception {
        mockMvc.perform(get("/api/v1/demo/accounts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].accountKey").value("owner"));
    }

    @Test
    @DisplayName("the setup status is public")
    void authStatusIsPublic() throws Exception {
        mockMvc.perform(get("/api/v1/auth/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.demoMode").value(true))
                .andExpect(jsonPath("$.setupRequired").value(false));
    }

    @Test
    @DisplayName("a login without the CSRF token is refused with 403")
    void loginWithoutCsrfTokenIsRefused() throws Exception {
        mockMvc.perform(
                        post("/api/v1/demo/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"accountKey\":\"owner\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));
    }

    @Test
    @DisplayName("a login with the CSRF token starts a session")
    void loginWithCsrfTokenStartsASession() throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"owner\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.accountType").value("OWNER"))
                        .andReturn();

        assertNotNull(
                sessionCookie(result.getResponse()), "The login must write the session cookie");
    }

    @Test
    @DisplayName("a broken JSON body is answered with 400, not with 500")
    void brokenJsonIsBadRequest() throws Exception {
        mockMvc.perform(
                        post("/api/v1/demo/login")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("a wrong HTTP method is answered with 400, not with 500")
    void wrongMethodIsBadRequest() throws Exception {
        mockMvc.perform(post("/api/v1/auth/status").with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("a manager only sees the locations of their own branches")
    void managerSeesOnlyTheirOwnLocations() throws Exception {
        AppUser manager = userRepository.findByDemoKey("manager-dm").orElseThrow();
        var dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        var mp = locationRepository.findByCodeIgnoreCase("MP").orElseThrow();
        var ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();

        Cookie session = signIn("manager-dm");

        String body =
                mockMvc.perform(get("/api/v1/locations").cookie(session))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();

        assertTrue(body.contains(dm.getName()), "The manager must see Dhanmondi");
        assertTrue(body.contains(mp.getName()), "The manager must see Mirpur");
        assertTrue(!body.contains(ut.getName()), "The manager must not see Uttara");

        assertTrue(
                assignmentRepository
                        .findActiveLocationIdsByUserId(manager.getId())
                        .contains(dm.getId()));
    }

    @Test
    @DisplayName("a location outside the scope of the manager is answered with 404")
    void locationOutsideTheScopeIsNotFound() throws Exception {
        var ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();

        Cookie session = signIn("manager-dm");

        mockMvc.perform(get("/api/v1/locations/{id}", ut.getId()).cookie(session))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("the owner sees every location")
    void ownerSeesEveryLocation() throws Exception {
        Cookie session = signIn("owner");

        mockMvc.perform(get("/api/v1/locations").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    @DisplayName("the list of accounts is sorted and paginated instead of failing")
    void userListIsSortedAndPaginated() throws Exception {
        Cookie session = signIn("owner");

        mockMvc.perform(get("/api/v1/users?size=50").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.totalItems").value(6));

        mockMvc.perform(get("/api/v1/users?sort=username&direction=ASC&size=50").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].username").value("demo.cashier"));
    }

    @Test
    @DisplayName("a manager may read the audit log of their own branches")
    void managerMayReadTheAuditLog() throws Exception {
        Cookie session = signIn("manager-dm");

        mockMvc.perform(get("/api/v1/audit-logs?size=10").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    @DisplayName("a manager may not read the business settings")
    void managerMayNotReadTheSettings() throws Exception {
        Cookie session = signIn("manager-dm");

        mockMvc.perform(get("/api/v1/settings").cookie(session))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("the password of a demo account is never accepted")
    void demoAccountCannotSignInWithAPassword() throws Exception {
        mockMvc.perform(
                        post("/api/v1/auth/login")
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"identifier\":\"demo.manager.dm\",\"password\":\"anything\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("the number of demo locations is the one the seeder writes")
    void demoLocationsAreSeeded() {
        assertEquals(4, locationRepository.count());
    }

    @Test
    @DisplayName("the permission catalogue and templates contain no AI entry")
    void permissionCatalogueAndTemplatesContainNoAi() throws Exception {
        Cookie session = signIn("owner");

        String catalogueBody =
                mockMvc.perform(get("/api/v1/permissions").cookie(session))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertTrue(!catalogueBody.contains("AI_USE"), "Permission catalogue must omit AI_USE");
        assertTrue(!catalogueBody.contains("\"AI\""), "Permission catalogue must omit AI module");

        String templatesBody =
                mockMvc.perform(get("/api/v1/permission-templates").cookie(session))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertTrue(
                !templatesBody.contains("AI_USE"),
                "Permission templates (after V15) must omit AI_USE");
    }

    @Test
    @DisplayName(
            "business.name appears only on authenticated /auth/me (with Merqo fallback) and never on public /auth/status or /demo/accounts")
    void businessNameNeverLeaksOnPublicEndpointsAndAppearsOnAuthMe() throws Exception {
        Cookie owner = signIn("owner");
        String distinctiveName = "Monoform-Probe-8B";
        try {
            mockMvc.perform(
                            put("/api/v1/settings")
                                    .cookie(owner)
                                    .with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"values\":{\"business.name\":\""
                                                    + distinctiveName
                                                    + "\"}}"))
                    .andExpect(status().isOk());

            for (String publicUrl :
                    java.util.List.of(
                            "/api/v1/auth/status",
                            "/api/v1/demo/accounts",
                            "/api/v1/health",
                            "/api/v1/health/ping")) {
                String raw =
                        mockMvc.perform(get(publicUrl))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString(StandardCharsets.UTF_8);
                assertFalse(
                        raw.contains(distinctiveName),
                        "Distinctive business name leaked on public endpoint " + publicUrl);
                JsonNode tree = objectMapper.readTree(raw);
                assertNoKeyRecursive(tree, "businessName", publicUrl, "$");
            }

            // Authenticated /auth/me includes the updated business name
            mockMvc.perform(get("/api/v1/auth/me").cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.businessName").value(distinctiveName));

            // Blank business.name falls back to "Merqo" on /auth/me and stays absent on
            // /auth/status
            mockMvc.perform(
                            put("/api/v1/settings")
                                    .cookie(owner)
                                    .with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"values\":{\"business.name\":\"   \"}}"))
                    .andExpect(status().isOk());

            String statusRaw =
                    mockMvc.perform(get("/api/v1/auth/status"))
                            .andExpect(status().isOk())
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            assertNoKeyRecursive(
                    objectMapper.readTree(statusRaw), "businessName", "/api/v1/auth/status", "$");

            mockMvc.perform(get("/api/v1/auth/me").cookie(owner))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.businessName").value("Merqo"));
        } finally {
            mockMvc.perform(
                            put("/api/v1/settings")
                                    .cookie(owner)
                                    .with(csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            "{\"values\":{\"business.name\":\"Merqo Demo Store\"}}"))
                    .andExpect(status().isOk());
        }
    }

    private static void assertNoKeyRecursive(
            JsonNode node, String forbiddenKey, String url, String path) {
        if (node == null || node.isNull()) return;
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String key = entry.getKey();
                assertFalse(
                        forbiddenKey.equals(key),
                        "Forbidden key '" + forbiddenKey + "' found at " + path + " on " + url);
                assertNoKeyRecursive(entry.getValue(), forbiddenKey, url, path + "." + key);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                assertNoKeyRecursive(node.get(i), forbiddenKey, url, path + "[" + i + "]");
            }
        }
    }

    /**
     * Signs a demo account in and returns the cookie that carries the session.
     *
     * @param accountKey the key of the demo account
     * @return the session cookie
     * @throws Exception when the login fails
     */
    private Cookie signIn(String accountKey) throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return sessionCookie(result.getResponse());
    }

    /**
     * The session cookie of one answer.
     *
     * @param response the answer of the login
     * @return the cookie, or {@code null} when the answer carries none
     */
    private static Cookie sessionCookie(MockHttpServletResponse response) {
        Cookie cookie = response.getCookie(SESSION_COOKIE);
        return cookie;
    }

    /**
     * The CSRF token of a request.
     *
     * @return the request post processor that adds the token
     */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor csrf() {
        return CsrfTestSupport.csrf();
    }
}
