package com.blockandsole.shared;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.IntegrationTest;
import com.blockandsole.shared.error.ApiException;
import jakarta.servlet.http.Cookie;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Problem Details, request IDs, CSRF and the closed-by-default rule. */
@IntegrationTest
@Import(ErrorHandlingTest.ProbeController.class)
class ErrorHandlingTest {

    @Autowired
    MockMvc mvc;

    /**
     * Sends a CSRF token the way the SPA does: take the XSRF-TOKEN cookie from an earlier
     * response and echo it in X-XSRF-TOKEN. Spring Security's csrf() test helper is avoided on
     * purpose: it swaps the token repository for every later test in the context.
     */
    private RequestPostProcessor spaCsrf() throws Exception {
        Cookie token = mvc.perform(get("/api/v1/site")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        if (token == null) {
            throw new AssertionError("No XSRF-TOKEN cookie issued");
        }
        return request -> {
            request.setCookies(token);
            request.addHeader("X-XSRF-TOKEN", token.getValue());
            return request;
        };
    }

    @Test
    void validationErrorsListEachFieldWithAStableCode() throws Exception {
        mvc.perform(post("/api/v1/test-probe/validate").with(user("probe")).with(spaCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"quantity\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.type").value("https://blockandsole.ca/problems/validation-failed"))
                .andExpect(jsonPath("$.errors", hasSize(3)))
                .andExpect(jsonPath("$.errors[0].field").value("email"))
                .andExpect(jsonPath("$.errors[2].field").value("quantity"))
                .andExpect(jsonPath("$.errors[2].code").value("Min"));
    }

    @Test
    void unreadableBodyIsAMalformedRequestWithoutParserDetails() throws Exception {
        mvc.perform(post("/api/v1/test-probe/validate").with(user("probe")).with(spaCsrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"))
                .andExpect(jsonPath("$.detail").value("The request body could not be read."));
    }

    @Test
    void businessErrorsKeepTheirCode() throws Exception {
        mvc.perform(get("/api/v1/test-probe/missing").with(user("probe")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Widget was not found."));
    }

    @Test
    void unexpectedErrorsHideInternalsAndCarryTheRequestId() throws Exception {
        mvc.perform(get("/api/v1/test-probe/boom").with(user("probe")).header("X-Request-Id", "test-request-0001"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string("X-Request-Id", "test-request-0001"))
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.requestId").value("test-request-0001"))
                .andExpect(jsonPath("$.detail").value("Something went wrong on our side. Please try again."));
    }

    @Test
    void unsafeIncomingRequestIdIsReplaced() throws Exception {
        mvc.perform(get("/api/v1/site").header("X-Request-Id", "<script>"))
                .andExpect(header().string("X-Request-Id", matchesPattern("[0-9a-f-]{36}")));
    }

    @Test
    void unknownApiRouteNeedsSignInFirst() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void unknownApiRouteForSignedInUserIsNotFound() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist").with(user("probe")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void routesOutsideTheApiAreClosed() throws Exception {
        mvc.perform(get("/admin/secret").with(user("probe")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void postWithoutCsrfTokenIsRejected() throws Exception {
        mvc.perform(post("/api/v1/test-probe/validate").with(user("probe"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"email\":\"a@b.ca\",\"quantity\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    void csrfCookieIsIssuedForTheSpa() throws Exception {
        mvc.perform(get("/api/v1/site"))
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
                .andExpect(cookie().sameSite("XSRF-TOKEN", "Lax"));
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    /** Test-only endpoints that trigger each kind of error. */
    @TestConfiguration
    @RestController
    static class ProbeController {

        record ProbeRequest(@NotBlank String name, @NotBlank @Email String email, @Min(1) int quantity) {
        }

        @PostMapping("/api/v1/test-probe/validate")
        ProbeRequest validate(@Valid @RequestBody ProbeRequest request) {
            return request;
        }

        @GetMapping("/api/v1/test-probe/missing")
        String missing() {
            throw ApiException.notFound("Widget");
        }

        @GetMapping("/api/v1/test-probe/boom")
        String boom() {
            throw new IllegalStateException("database password is hunter2");
        }
    }
}
