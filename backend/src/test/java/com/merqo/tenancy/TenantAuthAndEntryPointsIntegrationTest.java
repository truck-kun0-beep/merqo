package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.access.LocationType;
import com.merqo.common.error.ErrorCodes;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.integration.IntegrationClient;
import com.merqo.integration.IntegrationClientRepository;
import com.merqo.integration.SecretCipher;
import com.merqo.location.Location;
import com.merqo.location.LocationRepository;
import com.merqo.orders.domain.RequestSignature;
import com.merqo.tenancy.TenantProvisioningService.ProvisionedBusiness;

/**
 * Verifies Slice D authentication, session binding, integration HMAC directory lookup, demo mode
 * tenant scoping, and tenant suspension across multiple tenants.
 */
@SpringBootTest(properties = "merqo.demo-mode=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithoutDefaultTenant
class TenantAuthAndEntryPointsIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private TenantProvisioningService provisioningService;
    @Autowired private BusinessRepository businessRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private IntegrationClientRepository integrationClientRepository;
    @Autowired private IntegrationKeyDirectoryService integrationKeyDirectoryService;
    @Autowired private SecretCipher secretCipher;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private Clock clock;

    private final List<UUID> createdBusinesses = new ArrayList<>();

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        for (UUID businessId : createdBusinesses) {
            businessRepository
                    .findById(businessId)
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
            "login_directory resolves tenants cleanly, /auth/me returns business details, and sessions stay isolated")
    void loginDirectoryResolvesTenantsAndSessionStaysIsolated() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness alpha =
                provisioningService.createBusinessWithOwner(
                        "Alpha Apparel " + suffix,
                        "alpha-" + suffix,
                        "alpha.owner." + suffix,
                        "alpha." + suffix + "@example.com",
                        "StrongPassAlpha1!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness beta =
                provisioningService.createBusinessWithOwner(
                        "Beta Electronics " + suffix,
                        "beta-" + suffix,
                        "beta.owner." + suffix,
                        "beta." + suffix + "@example.com",
                        "StrongPassBeta1!",
                        "PRO",
                        false,
                        false);
        createdBusinesses.add(alpha.business().getId());
        createdBusinesses.add(beta.business().getId());

        // Seed distinct locations under Alpha and Beta directly via TenantContext.
        TenantContext.runWith(
                alpha.business().getId(),
                () -> {
                    Location locA =
                            new Location(
                                    UUID.randomUUID(),
                                    "AL1",
                                    "Alpha Main Branch " + suffix,
                                    LocationType.BRANCH,
                                    Instant.now(clock));
                    locationRepository.save(locA);
                });
        TenantContext.runWith(
                beta.business().getId(),
                () -> {
                    Location locB =
                            new Location(
                                    UUID.randomUUID(),
                                    "BT1",
                                    "Beta Main Branch " + suffix,
                                    LocationType.BRANCH,
                                    Instant.now(clock));
                    locationRepository.save(locB);
                });

        // Login via email for Alpha and verify /auth/me payload + clean TenantContext after HTTP.
        MvcResult alphaLogin =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"ALPHA."
                                                        + suffix
                                                        + "@example.com\",\"password\":\"StrongPassAlpha1!\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.businessName").value("Alpha Apparel " + suffix))
                        .andExpect(
                                jsonPath("$.business.id")
                                        .value(alpha.business().getId().toString()))
                        .andExpect(jsonPath("$.business.name").value("Alpha Apparel " + suffix))
                        .andExpect(jsonPath("$.business.slug").value("alpha-" + suffix))
                        .andExpect(jsonPath("$.business.planCode").value("TRIAL"))
                        .andExpect(jsonPath("$.business.status").value("ACTIVE"))
                        .andReturn();
        assertNull(TenantContext.get(), "TenantContext must be cleared after HTTP request");

        Cookie alphaCookie = alphaLogin.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(alphaCookie);

        // Login via username for Beta.
        MvcResult betaLogin =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"beta.owner."
                                                        + suffix
                                                        + "\",\"password\":\"StrongPassBeta1!\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.business.slug").value("beta-" + suffix))
                        .andExpect(jsonPath("$.business.planCode").value("PRO"))
                        .andReturn();
        Cookie betaCookie = betaLogin.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(betaCookie);

        // Alternating requests with Alpha and Beta cookies see strictly their own business &
        // locations.
        String alphaLocations =
                mockMvc.perform(get("/api/v1/locations").cookie(alphaCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(alphaLocations.contains("Beta Main Branch " + suffix));
        assertEquals(
                1,
                countOccurrences(alphaLocations, "Alpha Main Branch " + suffix),
                "Alpha should see its location");

        String betaLocations =
                mockMvc.perform(get("/api/v1/locations").cookie(betaCookie))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        assertFalse(betaLocations.contains("Alpha Main Branch " + suffix));
        assertEquals(
                1,
                countOccurrences(betaLocations, "Beta Main Branch " + suffix),
                "Beta should see its location");

        // GET /auth/me confirms each session carries its own business payload.
        mockMvc.perform(get("/api/v1/auth/me").cookie(alphaCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.business.id").value(alpha.business().getId().toString()));
        mockMvc.perform(get("/api/v1/auth/me").cookie(betaCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.business.id").value(beta.business().getId().toString()));
        assertNull(TenantContext.get());
    }

    @Test
    @DisplayName(
            "suspending a business blocks its session, login, and integration key immediately while another tenant works")
    void suspendedBusinessReturns403TenantSuspendedOnNextRequest() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness activeBiz =
                provisioningService.createBusinessWithOwner(
                        "Active Co " + suffix,
                        "active-" + suffix,
                        "active.owner." + suffix,
                        null,
                        "StrongPassActive1!",
                        "TRIAL",
                        false,
                        false);
        ProvisionedBusiness victimBiz =
                provisioningService.createBusinessWithOwner(
                        "Victim Co " + suffix,
                        "victim-" + suffix,
                        "victim.owner." + suffix,
                        null,
                        "StrongPassVictim1!",
                        "TRIAL",
                        false,
                        false);
        createdBusinesses.add(activeBiz.business().getId());
        createdBusinesses.add(victimBiz.business().getId());

        String victimKeyId = "mk_victim_" + suffix;
        String victimSecret = "ms_victim_secret_" + suffix;
        TenantContext.runWith(
                victimBiz.business().getId(),
                () -> {
                    IntegrationClient client =
                            new IntegrationClient(
                                    UUID.randomUUID(),
                                    "Victim Store",
                                    victimKeyId,
                                    secretCipher.encrypt(victimSecret),
                                    true,
                                    victimBiz.owner().getId(),
                                    Instant.now(clock),
                                    null);
                    integrationClientRepository.save(client);
                    integrationKeyDirectoryService.register(
                            victimKeyId,
                            client.getId(),
                            victimBiz.business().getId(),
                            Instant.now(clock));
                });

        // Sign in both before suspension.
        Cookie activeCookie =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"active.owner."
                                                        + suffix
                                                        + "\",\"password\":\"StrongPassActive1!\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie(SESSION_COOKIE);
        Cookie victimCookie =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"victim.owner."
                                                        + suffix
                                                        + "\",\"password\":\"StrongPassVictim1!\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie(SESSION_COOKIE);

        // Suspend Victim Co.
        victimBiz.business().setStatus(Business.Status.SUSPENDED);
        businessRepository.save(victimBiz.business());

        // Very next session request for suspended tenant returns 403 TENANT_SUSPENDED.
        mockMvc.perform(get("/api/v1/auth/me").cookie(victimCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.TENANT_SUSPENDED));
        mockMvc.perform(get("/api/v1/locations").cookie(victimCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.TENANT_SUSPENDED));

        // New login with valid credentials returns 403 TENANT_SUSPENDED; wrong password does not
        // leak suspension.
        mockMvc.perform(
                        post("/api/v1/auth/login")
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"identifier\":\"victim.owner."
                                                + suffix
                                                + "\",\"password\":\"WrongPassword1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.INVALID_CREDENTIALS));

        mockMvc.perform(
                        post("/api/v1/auth/login")
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"identifier\":\"victim.owner."
                                                + suffix
                                                + "\",\"password\":\"StrongPassVictim1!\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.TENANT_SUSPENDED));

        // Signed HMAC request for suspended tenant also fails with 403 TENANT_SUSPENDED.
        long ts = Instant.now(clock).getEpochSecond();
        String sig = RequestSignature.computeHex(victimSecret, ts, "");
        mockMvc.perform(
                        get("/integration/v1/orders/EXT-SUSP-1")
                                .header("X-Merqo-Key", victimKeyId)
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header("X-Merqo-Signature", sig))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.TENANT_SUSPENDED));

        // Active business keeps working normally.
        mockMvc.perform(get("/api/v1/auth/me").cookie(activeCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.business.status").value("ACTIVE"));

        // Re-activating restores access cleanly.
        victimBiz.business().setStatus(Business.Status.ACTIVE);
        businessRepository.save(victimBiz.business());
        mockMvc.perform(get("/api/v1/auth/me").cookie(victimCookie)).andExpect(status().isOk());
        mockMvc.perform(
                        get("/integration/v1/orders/EXT-SUSP-1")
                                .header("X-Merqo-Key", victimKeyId)
                                .header("X-Merqo-Timestamp", String.valueOf(ts))
                                .header("X-Merqo-Signature", sig))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.NOT_FOUND));
        assertNull(TenantContext.get());
    }

    @Test
    @DisplayName(
            "demo endpoints and simulator operate only on the demo business and auth/status reveals no tenant data")
    void demoEndpointsAreScopedToDemoBusinessOnlyAndStatusIsPrivate() throws Exception {
        // Public status never exposes businessName or tenant details.
        String statusBody =
                mockMvc.perform(get("/api/v1/auth/status"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.demoMode").value(true))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8);
        JsonNode statusJson = objectMapper.readTree(statusBody);
        assertFalse(statusJson.has("businessName"));
        assertFalse(statusJson.has("business"));
        assertFalse(statusJson.has("slug"));

        // Demo login binds to the demo business only.
        MvcResult demoRes =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"owner\"}"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.isDemo").value(true))
                        .andExpect(jsonPath("$.business.slug").value("demo"))
                        .andReturn();
        Cookie demoCookie = demoRes.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(demoCookie);
        mockMvc.perform(get("/api/v1/demo/simulator-info").cookie(demoCookie))
                .andExpect(status().isOk());

        // An owner of a non-demo business cannot access /api/v1/demo/simulator-info even when
        // demoMode=true.
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        ProvisionedBusiness nonDemo =
                provisioningService.createBusinessWithOwner(
                        "NonDemo Store " + suffix,
                        "nondemo-" + suffix,
                        "nondemo.owner." + suffix,
                        null,
                        "StrongPassNonDemo1!",
                        "TRIAL",
                        false,
                        false);
        createdBusinesses.add(nonDemo.business().getId());
        Cookie nonDemoCookie =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"nondemo.owner."
                                                        + suffix
                                                        + "\",\"password\":\"StrongPassNonDemo1!\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getCookie(SESSION_COOKIE);
        mockMvc.perform(get("/api/v1/demo/simulator-info").cookie(nonDemoCookie))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value(ErrorCodes.NOT_FOUND));
        assertNull(TenantContext.get());
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }
}
