package com.blockandsole.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.IntegrationTest;
import com.blockandsole.shared.config.CacheNames;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class SiteControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    CacheManager cacheManager;

    @BeforeEach
    void clearCache() {
        cacheManager.getCache(CacheNames.SITE_INFO).clear();
    }

    @Test
    void returnsPublicStoreDetailsFromTheDatabase() throws Exception {
        mvc.perform(get("/api/v1/site"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storeName").value("Block & Sole"))
                .andExpect(jsonPath("$.slogan").value("THE CULTURE. THE COMFORT. THE SOLE."))
                .andExpect(jsonPath("$.currency").value("CAD"))
                .andExpect(jsonPath("$.country").value("CA"))
                .andExpect(jsonPath("$.announcement").isNotEmpty())
                .andExpect(jsonPath("$.deliveryNote").isNotEmpty());
    }

    @Test
    void neverExposesPrivateSettings() throws Exception {
        String body = mvc.perform(get("/api/v1/site"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("America/Toronto");
    }

    @Test
    void cachesTheResultInRedis() throws Exception {
        mvc.perform(get("/api/v1/site")).andExpect(status().isOk());
        assertThat(cacheManager.getCache(CacheNames.SITE_INFO).get(org.springframework.cache.interceptor.SimpleKey.EMPTY))
                .isNotNull();
        // A second call is served from the cache and still deserializes correctly.
        mvc.perform(get("/api/v1/site"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.storeName").value("Block & Sole"));
    }
}
