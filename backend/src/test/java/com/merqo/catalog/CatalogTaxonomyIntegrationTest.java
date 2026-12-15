package com.merqo.catalog;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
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
import com.merqo.audit.AuditLog;
import com.merqo.audit.AuditLogRepository;
import com.merqo.common.web.CsrfTestSupport;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CatalogTaxonomyIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AuditLogRepository auditLogRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private Cookie signIn(String accountKey) throws Exception {
        MvcResult res =
                mockMvc.perform(
                                post("/api/v1/demo/login")
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"accountKey\":\"" + accountKey + "\"}"))
                        .andExpect(status().isOk())
                        .andReturn();
        return res.getResponse().getCookie("MERQO_SESSION");
    }

    private Cookie signInOwner() throws Exception {
        return signIn("owner");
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

    @Test
    @DisplayName(
            "physical delete removes unreferenced category/brand with audit rows, blocks in-use with 409, and enforces PRODUCT_EDIT")
    void deleteTaxonomyLifecycleBlockedAndPermissions() throws Exception {
        Cookie owner = signInOwner();
        Cookie cashier = signIn("cashier");
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        MvcResult unusedCatRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"UnusedCat-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID unusedCatId =
                UUID.fromString(
                        objectMapper
                                .readTree(unusedCatRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult unusedBrandRes =
                mockMvc.perform(
                                post("/api/v1/catalog/brands")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"UnusedBrand-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID unusedBrandId =
                UUID.fromString(
                        objectMapper
                                .readTree(unusedBrandRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        mockMvc.perform(
                        delete("/api/v1/catalog/categories/{id}", unusedCatId)
                                .cookie(cashier)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        delete("/api/v1/catalog/brands/{id}", unusedBrandId)
                                .cookie(cashier)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                        delete("/api/v1/catalog/categories/{id}", unusedCatId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isNoContent());

        mockMvc.perform(
                        delete("/api/v1/catalog/brands/{id}", unusedBrandId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isNoContent());

        List<AuditLog> catAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "categories", unusedCatId.toString());
        AuditLog catDeleted =
                catAudits.stream()
                        .filter(a -> "CATEGORY_DELETED".equals(a.getAction()))
                        .findFirst()
                        .orElseThrow();
        assertEquals("UnusedCat-" + suffix, catDeleted.getOldValues().get("name"));

        List<AuditLog> brandAudits =
                auditLogRepository.findByEntityTypeAndEntityIdOrderByOccurredAtAsc(
                        "brands", unusedBrandId.toString());
        AuditLog brandDeleted =
                brandAudits.stream()
                        .filter(a -> "BRAND_DELETED".equals(a.getAction()))
                        .findFirst()
                        .orElseThrow();
        assertEquals("UnusedBrand-" + suffix, brandDeleted.getOldValues().get("name"));

        MvcResult usedParentRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"UsedParent-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID usedParentId =
                UUID.fromString(
                        objectMapper
                                .readTree(usedParentRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult usedChildRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"name\":\"UsedChild-"
                                                        + suffix
                                                        + "\",\"parentId\":\""
                                                        + usedParentId
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID usedChildId =
                UUID.fromString(
                        objectMapper
                                .readTree(usedChildRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult usedBrandRes =
                mockMvc.perform(
                                post("/api/v1/catalog/brands")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"UsedBrand-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID usedBrandId =
                UUID.fromString(
                        objectMapper
                                .readTree(usedBrandRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult prodRes =
                mockMvc.perform(
                                post("/api/v1/catalog/products")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"productCode\":\"PRD-DEL-"
                                                        + suffix
                                                        + "\",\"name\":\"Blocked Item\","
                                                        + "\"categoryId\":\""
                                                        + usedChildId
                                                        + "\",\"brandId\":\""
                                                        + usedBrandId
                                                        + "\",\"sku\":\"SKU-DEL-"
                                                        + suffix
                                                        + "\",\"sellingPrice\":500.00}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID prodId =
                UUID.fromString(
                        objectMapper
                                .readTree(prodRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult blockedParent =
                mockMvc.perform(
                                delete("/api/v1/catalog/categories/{id}", usedParentId)
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf()))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value("CATEGORY_IN_USE"))
                        .andReturn();
        assertTrue(
                blockedParent
                        .getResponse()
                        .getContentAsString()
                        .toLowerCase()
                        .contains("deactivate"));

        MvcResult blockedChild =
                mockMvc.perform(
                                delete("/api/v1/catalog/categories/{id}", usedChildId)
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf()))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value("CATEGORY_IN_USE"))
                        .andReturn();
        assertTrue(
                blockedChild
                        .getResponse()
                        .getContentAsString()
                        .toLowerCase()
                        .contains("deactivate"));

        MvcResult blockedBrand =
                mockMvc.perform(
                                delete("/api/v1/catalog/brands/{id}", usedBrandId)
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf()))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.errorCode").value("BRAND_IN_USE"))
                        .andReturn();
        assertTrue(
                blockedBrand
                        .getResponse()
                        .getContentAsString()
                        .toLowerCase()
                        .contains("deactivate"));

        mockMvc.perform(
                        post("/api/v1/catalog/products/{id}/deactivate", prodId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        delete("/api/v1/catalog/categories/{id}", usedChildId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("CATEGORY_IN_USE"));

        mockMvc.perform(
                        delete("/api/v1/catalog/brands/{id}", usedBrandId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("BRAND_IN_USE"));
    }

    @Test
    @DisplayName(
            "categories and brands support case-insensitive q search, child-to-parent retention, active filter, sort by name, and pagination")
    void searchFilterSortAndPaginateCategoriesAndBrands() throws Exception {
        Cookie owner = signInOwner();
        Cookie cashier = signIn("cashier");
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        MvcResult alphaRootRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"AlphaSearchParent-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID alphaRootId =
                UUID.fromString(
                        objectMapper
                                .readTree(alphaRootRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult needleChildRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                "{\"name\":\"NeedleSneakers-"
                                                        + suffix
                                                        + "\",\"parentId\":\""
                                                        + alphaRootId
                                                        + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID needleChildId =
                UUID.fromString(
                        objectMapper
                                .readTree(needleChildRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());

        MvcResult inactiveCatRes =
                mockMvc.perform(
                                post("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"ZetaInactive-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID inactiveCatId =
                UUID.fromString(
                        objectMapper
                                .readTree(inactiveCatRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/catalog/categories/{id}/deactivate", inactiveCatId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(
                        get("/api/v1/catalog/categories")
                                .cookie(cashier)
                                .param("q", "needlesneakers-" + suffix))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$[?(@.id=='" + needleChildId + "')].name")
                                .value(hasItem("NeedleSneakers-" + suffix)))
                .andExpect(
                        jsonPath("$[?(@.id=='" + alphaRootId + "')].name")
                                .value(hasItem("AlphaSearchParent-" + suffix)));

        MvcResult inactiveListRes =
                mockMvc.perform(
                                get("/api/v1/catalog/categories")
                                        .cookie(owner)
                                        .param("q", suffix)
                                        .param("active", "false"))
                        .andExpect(status().isOk())
                        .andReturn();
        JsonNode inactiveArr =
                objectMapper.readTree(inactiveListRes.getResponse().getContentAsString());
        assertEquals(1, inactiveArr.size());
        assertEquals(inactiveCatId.toString(), inactiveArr.get(0).get("id").asText());
        assertFalse(inactiveArr.get(0).get("isActive").asBoolean());

        mockMvc.perform(
                        get("/api/v1/catalog/categories")
                                .cookie(owner)
                                .param("q", suffix)
                                .param("page", "0")
                                .param("size", "2")
                                .param("sort", "name")
                                .param("direction", "ASC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalItems").value(3))
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(
                        post("/api/v1/catalog/brands")
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"name\":\"BrandA-" + suffix + "\"}"))
                .andExpect(status().isCreated());
        MvcResult brandBRes =
                mockMvc.perform(
                                post("/api/v1/catalog/brands")
                                        .cookie(owner)
                                        .with(CsrfTestSupport.csrf())
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content("{\"name\":\"BrandB-" + suffix + "\"}"))
                        .andExpect(status().isCreated())
                        .andReturn();
        UUID brandBId =
                UUID.fromString(
                        objectMapper
                                .readTree(brandBRes.getResponse().getContentAsString())
                                .get("id")
                                .asText());
        mockMvc.perform(
                        post("/api/v1/catalog/brands/{id}/deactivate", brandBId)
                                .cookie(owner)
                                .with(CsrfTestSupport.csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/catalog/brands").cookie(owner).param("q", "branda-" + suffix))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(
                        get("/api/v1/catalog/brands")
                                .cookie(owner)
                                .param("q", suffix)
                                .param("active", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(brandBId.toString()));

        mockMvc.perform(
                        get("/api/v1/catalog/brands")
                                .cookie(owner)
                                .param("q", suffix)
                                .param("page", "0")
                                .param("size", "1")
                                .param("sort", "name")
                                .param("direction", "DESC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].name").value("BrandB-" + suffix));
    }
}
