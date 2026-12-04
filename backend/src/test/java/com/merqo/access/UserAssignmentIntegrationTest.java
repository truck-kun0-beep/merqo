package com.merqo.access;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.merqo.common.web.CsrfTestSupport;
import com.merqo.location.LocationRepository;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserAssignmentIntegrationTest {

    @Autowired private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired private LocationRepository locationRepository;
    @Autowired private LocationAssignmentRepository assignmentRepository;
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

    private UUID createUser(Cookie owner, String username, AccountType type) throws Exception {
        String body =
                """
                {
                  "username": "%s",
                  "fullName": "%s",
                  "accountType": "%s",
                  "password": "TestPassword!234",
                  "maxDiscountPercent": 5.00,
                  "templateIds": []
                }
                """
                        .formatted(username, username, type.name());

        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/users/create")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(body))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode json = objectMapper.readTree(res.getResponse().getContentAsString());
        return UUID.fromString(json.get("id").asText());
    }

    @Test
    @DisplayName(
            "assigns staff to managed branch & warehouse, enforces warehouse staff-only, and handles primary manager replace flow")
    void locationAssignmentsAndManagerReplacementFlow() throws Exception {
        Cookie owner = signInOwner();
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        UUID staffUserId = createUser(owner, "staff.a3." + suffix, AccountType.STAFF);
        UUID mgrUserId = createUser(owner, "mgr.a3." + suffix, AccountType.MANAGER);
        UUID secondMgrId = createUser(owner, "mgr2.a3." + suffix, AccountType.MANAGER);

        var dm = locationRepository.findByCodeIgnoreCase("DM").orElseThrow();
        var mp = locationRepository.findByCodeIgnoreCase("MP").orElseThrow();
        var ut = locationRepository.findByCodeIgnoreCase("UT").orElseThrow();
        var wh = locationRepository.findByCodeIgnoreCase("WH").orElseThrow();

        try {
            // 1. Staff assigned to a branch that already has a primary manager -> 201 Created
            mockMvc.perform(
                            post("/api/v1/assignments")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                        {
                                          "userId": "%s",
                                          "locationId": "%s",
                                          "assignmentType": "STAFF",
                                          "replaceExisting": false
                                        }
                                        """
                                                    .formatted(staffUserId, dm.getId())))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.assignmentType").value("STAFF"));

            // 2. Staff assigned to warehouse -> 201 Created
            mockMvc.perform(
                            post("/api/v1/assignments")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                        {
                                          "userId": "%s",
                                          "locationId": "%s",
                                          "assignmentType": "STAFF",
                                          "replaceExisting": false
                                        }
                                        """
                                                    .formatted(staffUserId, wh.getId())))
                    .andExpect(status().isCreated());

            // 3. Manager assigned as MANAGER to warehouse -> refused with clear message (not
            // generic)
            mockMvc.perform(
                            post("/api/v1/assignments")
                                    .cookie(owner)
                                    .with(CsrfTestSupport.csrf())
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(
                                            """
                                        {
                                          "userId": "%s",
                                          "locationId": "%s",
                                          "assignmentType": "MANAGER",
                                          "replaceExisting": false
                                        }
                                        """
                                                    .formatted(mgrUserId, wh.getId())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.errorCode").value("ASSIGNMENT_NOT_ALLOWED"))
                    .andExpect(
                            jsonPath(
                                    "$.detail",
                                    not(containsString("This assignment is not allowed:"))));

            // 4. Manager assigned to managed branch MP without replaceExisting -> 409
            // PRIMARY_MANAGER_EXISTS, then replaceExisting=true succeeds (and restore demo MP
            // manager)
            LocationAssignment originalMpMgr =
                    assignmentRepository
                            .findFirstByLocationIdAndAssignmentTypeAndEndedAtIsNull(
                                    mp.getId(), AssignmentType.MANAGER)
                            .orElseThrow();
            try {
                mockMvc.perform(
                                post("/api/v1/assignments")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                            {
                                              "userId": "%s",
                                              "locationId": "%s",
                                              "assignmentType": "MANAGER",
                                              "replaceExisting": false
                                            }
                                            """
                                                        .formatted(mgrUserId, mp.getId())))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value("PRIMARY_MANAGER_EXISTS"))
                        .andExpect(
                                jsonPath(
                                        "$.detail",
                                        not(containsString("This assignment is not allowed:"))));

                mockMvc.perform(
                                post("/api/v1/assignments")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                            {
                                              "userId": "%s",
                                              "locationId": "%s",
                                              "assignmentType": "MANAGER",
                                              "replaceExisting": true
                                            }
                                            """
                                                        .formatted(mgrUserId, mp.getId())))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.assignmentType").value("MANAGER"));
            } finally {
                mockMvc.perform(
                        post("/api/v1/assignments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                    {
                                      "userId": "%s",
                                      "locationId": "%s",
                                      "assignmentType": "MANAGER",
                                      "replaceExisting": true
                                    }
                                    """
                                                .formatted(originalMpMgr.getUserId(), mp.getId())));
            }

            // 5. Manager assigned to branch UT when it has no active manager -> 201 Created (and
            // restore demo UT manager)
            LocationAssignment originalUtMgr =
                    assignmentRepository
                            .findFirstByLocationIdAndAssignmentTypeAndEndedAtIsNull(
                                    ut.getId(), AssignmentType.MANAGER)
                            .orElseThrow();
            try {
                mockMvc.perform(
                                post("/api/v1/assignments/{id}/end", originalUtMgr.getId())
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf()))
                        .andExpect(status().isOk());

                mockMvc.perform(
                                post("/api/v1/assignments")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                            {
                                              "userId": "%s",
                                              "locationId": "%s",
                                              "assignmentType": "MANAGER",
                                              "replaceExisting": false
                                            }
                                            """
                                                        .formatted(secondMgrId, ut.getId())))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.assignmentType").value("MANAGER"));
            } finally {
                mockMvc.perform(
                        post("/api/v1/assignments")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                    {
                                      "userId": "%s",
                                      "locationId": "%s",
                                      "assignmentType": "MANAGER",
                                      "replaceExisting": true
                                    }
                                    """
                                                .formatted(originalUtMgr.getUserId(), ut.getId())));
            }
        } finally {
            jdbcTemplate.update(
                    "DELETE FROM app_users WHERE id IN (?, ?, ?)",
                    staffUserId,
                    mgrUserId,
                    secondMgrId);
        }
    }
}
