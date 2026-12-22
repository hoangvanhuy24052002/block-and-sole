package com.blockandsole.shared.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** docs/api.md promises the request path in every error; Spring stopped adding it in Framework 7 (D131). */
@IntegrationTest
class ProblemInstanceTest {

    @Autowired MockMvc mvc;

    @Test
    void errorsNameTheRequestPath() throws Exception {
        Browser browser = new Browser(mvc);
        browser.perform(get("/api/v1/products/no-such-shoe"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.instance").value("/api/v1/products/no-such-shoe"));
        browser.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.instance").value("/api/v1/auth/login"));
    }
}
