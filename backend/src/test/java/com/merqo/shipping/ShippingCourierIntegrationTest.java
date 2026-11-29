package com.merqo.shipping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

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
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.shipping.config.CourierProperties;
import com.merqo.shipping.domain.Courier;
import com.merqo.shipping.service.CourierLocationService;
import com.merqo.shipping.service.ShippingService;

/**
 * Integration tests of the shipping endpoints of Phase 6 slice B1.
 *
 * <p>They run against the real PostgreSQL database {@code merqo_test} and prove that:
 *
 * <ul>
 *   <li>the courier list shows the mode and never a secret,
 *   <li>the location endpoints serve the cached directory,
 *   <li>the permissions are enforced, and
 *   <li>the credentials of a courier never reach a response, an audit row or a log line.
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ShippingCourierIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper json;
    @Autowired private ShippingService shippingService;
    @Autowired private CourierLocationService locationService;
    @Autowired private CourierProperties courierProperties;
    @Autowired private AuditLogRepository auditLogRepository;

    @Test
    @DisplayName("the courier list shows the mode, the capabilities and never a secret")
    void theCourierListShowsTheModeAndNoSecret() throws Exception {
        Cookie owner = signIn("owner");

        String body =
                mockMvc.perform(get("/api/v1/shipping/couriers").cookie(owner))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.length()").value(2))
                        .andExpect(jsonPath("$[0].courier").value("PATHAO"))
                        .andExpect(jsonPath("$[0].displayName").value("Pathao"))
                        .andExpect(jsonPath("$[0].needsLocationIds").value(true))
                        .andExpect(jsonPath("$[1].courier").value("STEADFAST"))
                        .andExpect(jsonPath("$[1].needsLocationIds").value(false))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);

        assertFalse(
                body.toLowerCase(Locale.ROOT).contains("secret"),
                "The courier list must not carry anything that looks like a secret: " + body);
        assertFalse(body.contains("apiKey"), "The courier list must not carry a key.");
        assertFalse(body.contains("password"), "The courier list must not carry a password.");
        assertFalse(body.contains("clientId"), "The courier list must not carry a client id.");
    }

    @Test
    @DisplayName("the credential check of the mock courier says mock mode")
    void theCredentialCheckOfTheMockCourierSaysMockMode() throws Exception {
        Cookie owner = signIn("owner");

        mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/credentials").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courier").value("PATHAO"))
                .andExpect(jsonPath("$.configured").value(true))
                .andExpect(jsonPath("$.reachable").value(true))
                .andExpect(jsonPath("$.message").value("mock mode"));
    }

    @Test
    @DisplayName("the credential check of a courier without an adapter explains itself")
    void theCredentialCheckOfAStubExplainsItself() throws Exception {
        Cookie owner = signIn("owner");

        mockMvc.perform(get("/api/v1/shipping/couriers/STEADFAST/credentials").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courier").value("STEADFAST"))
                .andExpect(jsonPath("$.configured").value(false))
                .andExpect(jsonPath("$.reachable").value(false))
                .andExpect(
                        jsonPath("$.message")
                                .value(org.hamcrest.Matchers.containsString("not implemented")));
    }

    @Test
    @DisplayName("the cities of the courier are served from the cache and are seeded")
    void theCitiesAreServedFromTheCache() throws Exception {
        Cookie owner = signIn("owner");

        String body =
                mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/cities").cookie(owner))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);

        JsonNode cities = json.readTree(body);
        assertTrue(cities.size() > 0, "The seeded directory must hold cities.");
        assertTrue(
                cities.get(0).has("externalId"),
                "A city must carry the identifier of the courier.");
        assertTrue(cities.get(0).has("name"), "A city must carry a name.");
        assertEquals("CITY", cities.get(0).get("kind").asString());

        // The cache really holds the rows now.
        assertTrue(locationService.hasCities(Courier.PATHAO));
    }

    @Test
    @DisplayName("the zones of a city are served from the cache")
    void theZonesAreServedFromTheCache() throws Exception {
        Cookie owner = signIn("owner");
        locationService.seedMockDirectory(Courier.PATHAO);

        mockMvc.perform(
                        get("/api/v1/shipping/couriers/PATHAO/zones")
                                .param("cityId", "1")
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(12))
                .andExpect(jsonPath("$[0].kind").value("ZONE"));
    }

    @Test
    @DisplayName("the areas of a zone are served from the cache")
    void theAreasAreServedFromTheCache() throws Exception {
        Cookie owner = signIn("owner");
        locationService.seedMockDirectory(Courier.PATHAO);

        mockMvc.perform(
                        get("/api/v1/shipping/couriers/PATHAO/areas")
                                .param("zoneId", "298")
                                .cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6))
                .andExpect(jsonPath("$[0].kind").value("AREA"));
    }

    @Test
    @DisplayName("a zone without a city is refused, because the query is missing")
    void aZoneWithoutACityIsRefused() throws Exception {
        Cookie owner = signIn("owner");

        mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/zones").cookie(owner))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("an unknown courier is answered with 404, so it does not exist for the caller")
    void anUnknownCourierIsNotFound() throws Exception {
        Cookie owner = signIn("owner");

        mockMvc.perform(get("/api/v1/shipping/couriers/redx/cities").cookie(owner))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("the owner may refresh the location cache and it is audited")
    void theOwnerMayRefreshTheLocationCache() throws Exception {
        Cookie owner = signIn("owner");

        mockMvc.perform(
                        post("/api/v1/shipping/couriers/PATHAO/locations/refresh")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.courier").value("PATHAO"));

        boolean audited =
                auditLogRepository.findAll().stream()
                        .map(AuditLog::getAction)
                        .anyMatch(
                                action ->
                                        AuditAction.COURIER_LOCATIONS_REFRESHED
                                                .name()
                                                .equals(action));
        assertTrue(audited, "The refresh of the location cache must be audited.");
    }

    @Test
    @DisplayName("a staff member without the shipping permission may not read the courier list")
    void aStaffMemberWithoutThePermissionIsRefused() throws Exception {
        Cookie cashier = signIn("cashier");

        mockMvc.perform(get("/api/v1/shipping/couriers").cookie(cashier))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
    }

    @Test
    @DisplayName("a staff member without the shipping permission may not read the locations")
    void aStaffMemberWithoutThePermissionMayNotReadTheLocations() throws Exception {
        Cookie cashier = signIn("cashier");

        mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/cities").cookie(cashier))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a staff member without the shipping permission may not refresh the locations")
    void aStaffMemberWithoutThePermissionMayNotRefresh() throws Exception {
        Cookie cashier = signIn("cashier");

        mockMvc.perform(
                        post("/api/v1/shipping/couriers/PATHAO/locations/refresh")
                                .cookie(cashier)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("the online order staff may read the courier list and the locations")
    void theOnlineOrderStaffMayReadTheCourierList() throws Exception {
        Cookie orders = signIn("orders");

        mockMvc.perform(get("/api/v1/shipping/couriers").cookie(orders)).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/cities").cookie(orders))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("an anonymous caller gets 401 on the courier list")
    void anAnonymousCallerIsUnauthenticated() throws Exception {
        mockMvc.perform(get("/api/v1/shipping/couriers")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("no answer of the shipping API ever carries the configured courier secrets")
    void noShippingAnswerCarriesASecret() throws Exception {
        String fakePathaoSecret = "fake-pathao-client-secret-9f3a";
        String fakeSteadfastSecret = "fake-steadfast-secret-key-7b2c";
        String fakePathaoPassword = "fake-pathao-password-4d1e";

        courierProperties.getPathao().setClientSecret(fakePathaoSecret);
        courierProperties.getPathao().setPassword(fakePathaoPassword);
        courierProperties.getSteadfast().setSecretKey(fakeSteadfastSecret);

        try {
            Cookie owner = signIn("owner");

            String couriers =
                    mockMvc.perform(get("/api/v1/shipping/couriers").cookie(owner))
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            String credentials =
                    mockMvc.perform(
                                    get("/api/v1/shipping/couriers/PATHAO/credentials")
                                            .cookie(owner))
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);
            String cities =
                    mockMvc.perform(get("/api/v1/shipping/couriers/PATHAO/cities").cookie(owner))
                            .andReturn()
                            .getResponse()
                            .getContentAsString(StandardCharsets.UTF_8);

            for (String body : java.util.List.of(couriers, credentials, cities)) {
                assertFalse(
                        body.contains(fakePathaoSecret),
                        "A shipping answer carried the Pathao client secret.");
                assertFalse(
                        body.contains(fakePathaoPassword),
                        "A shipping answer carried the Pathao password.");
                assertFalse(
                        body.contains(fakeSteadfastSecret),
                        "A shipping answer carried the Steadfast secret key.");
            }

            for (AuditLog row : auditLogRepository.findAll()) {
                String values =
                        String.valueOf(row.getOldValues()) + String.valueOf(row.getNewValues());
                assertFalse(
                        values.contains(fakePathaoSecret),
                        "The audit log carried the Pathao client secret.");
                assertFalse(
                        values.contains(fakeSteadfastSecret),
                        "The audit log carried the Steadfast secret key.");
            }
        } finally {
            courierProperties.getPathao().setClientSecret("");
            courierProperties.getPathao().setPassword("");
            courierProperties.getSteadfast().setSecretKey("");
        }
    }

    @Test
    @DisplayName("the toString of the courier configuration never prints a secret")
    void theConfigurationNeverPrintsASecret() {
        courierProperties.getPathao().setClientSecret("never-print-this");
        courierProperties.getSteadfast().setSecretKey("never-print-this-either");

        String printed = courierProperties.toString();
        assertFalse(printed.contains("never-print-this"), "The configuration printed a secret.");
        assertNotNull(printed);
    }

    @Test
    @DisplayName("the shipping service reports the mock mode in the test profile")
    void theShippingServiceReportsTheMode() {
        assertEquals("mock", shippingService.mode());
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
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie cookie = result.getResponse().getCookie("MERQO_SESSION");
        assertNotNull(cookie, "The sign in must write the session cookie.");
        return cookie;
    }
}
