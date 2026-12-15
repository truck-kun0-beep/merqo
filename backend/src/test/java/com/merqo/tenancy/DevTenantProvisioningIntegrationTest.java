package com.merqo.tenancy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.merqo.common.web.CsrfTestSupport;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DevTenantProvisioningIntegrationTest {

    private static final String SESSION_COOKIE = "MERQO_SESSION";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    @DisplayName("Dev provisioning controller is restricted to dev/test profiles and owner callers")
    void devProvisioningEndpointRequiresDevOrTestProfileAndOwner() throws Exception {
        Profile profile = DevTenantProvisioningController.class.getAnnotation(Profile.class);
        assertNotNull(profile);
        assertArrayEquals(new String[] {"dev", "test"}, profile.value());

        // Non-owner demo account is rejected with 403
        Cookie cashierCookie = loginDemo("cashier");
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toLowerCase();
        mockMvc.perform(
                        post("/api/v1/dev/tenancy/businesses")
                                .cookie(cashierCookie)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "businessName":"Forbidden Shop %s",
                                          "slug":"forbid-%s",
                                          "ownerUsername":"forbid.owner.%s",
                                          "ownerPassword":"StrongPass#1234"
                                        }
                                        """
                                                .formatted(tag, tag, tag)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));

        // Owner provisions an isolated business and new owner logs in with isolated state
        Cookie demoOwnerCookie = loginDemo("owner");
        MvcResult created =
                mockMvc.perform(
                                post("/api/v1/dev/tenancy/businesses")
                                        .cookie(demoOwnerCookie)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "businessName":"Hook Shop %s",
                                                  "slug":"hook-%s",
                                                  "ownerUsername":"hook.owner.%s",
                                                  "ownerEmail":"hook.%s@example.com",
                                                  "ownerPassword":"StrongPass#1234"
                                                }
                                                """
                                                        .formatted(tag, tag, tag, tag)))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.slug").value("hook-" + tag))
                        .andExpect(jsonPath("$.status").value("ACTIVE"))
                        .andReturn();

        JsonNode createdJson = objectMapper.readTree(created.getResponse().getContentAsString());
        String bizId = createdJson.get("businessId").asString();

        MvcResult bLogin =
                mockMvc.perform(
                                post("/api/v1/auth/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"identifier\":\"hook.owner."
                                                        + tag
                                                        + "\",\"password\":\"StrongPass#1234\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie bCookie = bLogin.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(bCookie);

        mockMvc.perform(get("/api/v1/auth/me").cookie(bCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.business.id").value(bizId))
                .andExpect(jsonPath("$.business.slug").value("hook-" + tag));

        MvcResult bLocs =
                mockMvc.perform(get("/api/v1/locations").cookie(bCookie))
                        .andExpect(status().isOk())
                        .andReturn();
        assertEquals("[]", bLocs.getResponse().getContentAsString());
    }

    private Cookie loginDemo(String accountKey) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        Cookie c = res.getResponse().getCookie(SESSION_COOKIE);
        assertNotNull(c);
        return c;
    }
}
