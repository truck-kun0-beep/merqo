package com.merqo.user;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.merqo.common.web.CsrfTestSupport;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserOverridesIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AppUserRepository userRepository;
    @Autowired private JdbcTemplate jdbcTemplate;

    private Cookie signInOwner() throws Exception {
        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"owner\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return result.getResponse().getCookie("MERQO_SESSION");
    }

    @Test
    @DisplayName(
            "PUT /users/{id}/overrides rejects duplicate and conflicting ALLOW+DENY pairs with 422 VALIDATION_FAILED")
    void overridesEndpointRejectsDuplicatesAndConflicts() throws Exception {
        Cookie owner = signInOwner();
        AppUser target =
                userRepository.findAll().stream()
                        .filter(u -> u.getAccountType() == com.merqo.access.AccountType.STAFF)
                        .findFirst()
                        .orElseThrow();

        String duplicateBody =
                """
                {
                  "overrides": [
                    { "permission": "POS_SELL", "effect": "ALLOW", "locationId": null },
                    { "permission": "POS_SELL", "effect": "ALLOW", "locationId": null }
                  ]
                }
                """;

        mockMvc.perform(
                        put("/api/v1/users/{id}/overrides", target.getId())
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(duplicateBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        String conflictingBody =
                """
                {
                  "overrides": [
                    { "permission": "POS_SELL", "effect": "ALLOW", "locationId": null },
                    { "permission": "POS_SELL", "effect": "DENY", "locationId": null }
                  ]
                }
                """;

        mockMvc.perform(
                        put("/api/v1/users/{id}/overrides", target.getId())
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(conflictingBody))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    @Test
    @Transactional
    @DisplayName(
            "DB unique constraint prevents conflicting ALLOW and DENY override rows for same user+permission+null location")
    void dbUniqueIndexPreventsDuplicateAndConflictingOverrideRows() {
        AppUser owner = userRepository.findByDemoKey("owner").orElseThrow();
        AppUser target =
                userRepository.findAll().stream()
                        .filter(u -> u.getAccountType() == com.merqo.access.AccountType.STAFF)
                        .findFirst()
                        .orElseThrow();

        jdbcTemplate.update(
                "INSERT INTO user_permission_overrides (id, business_id, user_id, permission, effect, location_id, created_by, created_at) "
                        + "VALUES (?, current_setting('app.business_id')::uuid, ?, 'POS_VIEW_SALES', 'ALLOW', NULL, ?, NOW())",
                UUID.randomUUID(),
                target.getId(),
                owner.getId());

        assertThrows(
                DataIntegrityViolationException.class,
                () ->
                        jdbcTemplate.update(
                                "INSERT INTO user_permission_overrides (id, business_id, user_id, permission, effect, location_id, created_by, created_at) "
                                        + "VALUES (?, current_setting('app.business_id')::uuid, ?, 'POS_VIEW_SALES', 'DENY', NULL, ?, NOW())",
                                UUID.randomUUID(),
                                target.getId(),
                                owner.getId()));
    }
}
