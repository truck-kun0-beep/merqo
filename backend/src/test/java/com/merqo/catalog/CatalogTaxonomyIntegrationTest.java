package com.merqo.catalog;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.merqo.common.web.CsrfTestSupport;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogTaxonomyIntegrationTest {

    @Autowired private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private Cookie signInOwner() throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"owner\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return res.getResponse().getCookie("MERQO_SESSION");
    }

    @Test
    @DisplayName(
            "category tree enforces max depth 2, supports move to top level, returns productCount, and blocks deactivation with CATEGORY_IN_USE")
    void categoryAndBrandLifecycleAndProductCounts() throws Exception {
        Cookie owner = signInOwner();
        String suffix = UUID.randomUUID().toString().substring(0, 6);

        MvcResult parentRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"Root-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.productCount").value(0))
                        .andReturn();
        UUID parentId =
                UUID.fromString(
                        objectMapper
                                .readTree(parentRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult otherRootRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"AltRoot-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID otherRootId =
                UUID.fromString(
                        objectMapper
                                .readTree(otherRootRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult childRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"name\":\"Child-"
                                                        + suffix
                                                        + "\",\"parentId\":\""
                                                        + parentId
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.parentId").value(parentId.toString()))
                        .andReturn();
        UUID childId =
                UUID.fromString(
                        objectMapper
                                .readTree(childRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        // Creating depth 3 is rejected
        mockMvc.perform(
                        post("/api/v1/catalog/categories")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"name\":\"Depth3-"
                                                + suffix
                                                + "\",\"parentId\":\""
                                                + childId
                                                + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Moving parent that already has child under AltRoot is rejected (would create depth 3)
        mockMvc.perform(
                        put("/api/v1/catalog/categories/{id}", parentId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"parentId\":\"" + otherRootId + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Create brand and product assigned to Child + Brand
        MvcResult brandRes =
                mockMvc.perform(
                                post("/api/v1/catalog/brands")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"Brand-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.productCount").value(0))
                        .andReturn();
        UUID brandId =
                UUID.fromString(
                        objectMapper
                                .readTree(brandRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult prodRes =
                mockMvc.perform(
                                post("/api/v1/catalog/products")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"productCode\":\"CODE-"
                                                        + suffix
                                                        + "\",\"name\":\"Item "
                                                        + suffix
                                                        + "\",\"categoryId\":\""
                                                        + childId
                                                        + "\",\"brandId\":\""
                                                        + brandId
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        JsonNode prodJson = objectMapper.readTree(prodRes.getResponse().getContentAsString());
        UUID prodId = UUID.fromString(prodJson.get("id").asText());

        // List categories and brands show productCount == 1
        mockMvc.perform(get("/api/v1/catalog/categories").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + childId + "')].productCount", hasItem(1)));

        mockMvc.perform(get("/api/v1/catalog/brands").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + brandId + "')].productCount", hasItem(1)));

        // Move child to top level (clearParent: true) and rename
        mockMvc.perform(
                        put("/api/v1/catalog/categories/{id}", childId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"name\":\"Promoted-"
                                                + suffix
                                                + "\",\"clearParent\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Promoted-" + suffix))
                .andExpect(jsonPath("$.parentId").doesNotExist());

        // Deactivate category and brand blocked with CATEGORY_IN_USE while product active
        mockMvc.perform(
                        post("/api/v1/catalog/categories/{id}/deactivate", childId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CATEGORY_IN_USE"));

        mockMvc.perform(
                        post("/api/v1/catalog/brands/{id}/deactivate", brandId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CATEGORY_IN_USE"));

        // After product deactivation, both category and brand can deactivate & reactivate cleanly
        mockMvc.perform(
                        post("/api/v1/catalog/products/{id}/deactivate", prodId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        post("/api/v1/catalog/categories/{id}/deactivate", childId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));

        mockMvc.perform(
                        post("/api/v1/catalog/brands/{id}/deactivate", brandId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isActive").value(false));
    }
}
