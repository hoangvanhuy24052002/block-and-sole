package com.blockandsole.customer;

import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static com.blockandsole.auth.AuthTestSupport.signUp;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.auth.AuthTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class AccountControllerTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ObjectMapper json;

    Browser customer;

    @BeforeEach
    void signIn() throws Exception {
        customer = new Browser(mvc);
        signUp(customer, jdbc, newEmail());
    }

    static String address(String postalCode, boolean makeDefault) {
        return """
                {"firstName":"Avery","lastName":"Stone","line1":"100 Queen St W","city":"Toronto",
                 "province":"ON","postalCode":"%s","phone":"416 555 0100","makeDefault":%s}"""
                .formatted(postalCode, makeDefault);
    }

    private long create(Browser browser, String body) throws Exception {
        String response = browser.perform(post("/api/v1/account/addresses")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(response);
        return node.get("id").asLong();
    }

    private ResultActions list(Browser browser) throws Exception {
        return browser.perform(get("/api/v1/account/addresses"));
    }

    @Test
    void anonymousVisitorsAreAskedToSignIn() throws Exception {
        new Browser(mvc).perform(get("/api/v1/account/profile"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void profileCanBeReadAndUpdated() throws Exception {
        customer.perform(put("/api/v1/account/profile").contentType(MediaType.APPLICATION_JSON).content("""
                        {"firstName":" Jordan ","lastName":"Lee","phone":"+1 604 555 0199","birthDate":"1994-05-17"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Jordan"))
                .andExpect(jsonPath("$.phone").value("+1 604 555 0199"));

        customer.perform(get("/api/v1/account/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastName").value("Lee"))
                .andExpect(jsonPath("$.birthDate").value("1994-05-17"))
                .andExpect(jsonPath("$.emailVerified").value(false));
    }

    @Test
    void invalidProfileFieldsAreReportedPerField() throws Exception {
        customer.perform(put("/api/v1/account/profile").contentType(MediaType.APPLICATION_JSON).content("""
                        {"firstName":"","lastName":"Lee","phone":"call me","birthDate":"2999-01-01"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors", hasSize(3)));
    }

    @Test
    void firstAddressIsTheDefaultAndPostalCodesAreNormalised() throws Exception {
        create(customer, address("m5h2n2", false));
        list(customer)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].isDefault").value(true))
                .andExpect(jsonPath("$[0].postalCode").value("M5H 2N2"))
                .andExpect(jsonPath("$[0].country").value("CA"));
    }

    @Test
    void choosingANewDefaultMovesTheFlag() throws Exception {
        long first = create(customer, address("M5H 2N2", false));
        long second = create(customer, address("K1A 0B1", true));
        list(customer)
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[0].isDefault").value(true))
                .andExpect(jsonPath("$[1].isDefault").value(false));

        customer.perform(post("/api/v1/account/addresses/" + first + "/default")).andExpect(status().isOk());
        list(customer).andExpect(jsonPath("$[0].id").value(first));
    }

    @Test
    void deletingTheDefaultPromotesAnotherAddress() throws Exception {
        long first = create(customer, address("M5H 2N2", false));
        long second = create(customer, address("K1A 0B1", false));
        customer.perform(delete("/api/v1/account/addresses/" + first)).andExpect(status().isNoContent());
        list(customer)
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(second))
                .andExpect(jsonPath("$[0].isDefault").value(true));
    }

    @Test
    void invalidAddressesAreRefused() throws Exception {
        customer.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                        .content(address("D1A 1A1", false)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("postalCode"));
        customer.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                        .content(address("M5H 2N2", false).replace("\"ON\"", "\"XX\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("province"));
    }

    @Test
    void anotherCustomersAddressBehavesAsMissing() throws Exception {
        long mine = create(customer, address("M5H 2N2", false));
        Browser other = new Browser(mvc);
        signUp(other, jdbc, newEmail());

        other.perform(put("/api/v1/account/addresses/" + mine).contentType(MediaType.APPLICATION_JSON)
                        .content(address("K1A 0B1", false)))
                .andExpect(status().isNotFound());
        other.perform(post("/api/v1/account/addresses/" + mine + "/default")).andExpect(status().isNotFound());
        other.perform(delete("/api/v1/account/addresses/" + mine)).andExpect(status().isNotFound());
        list(other).andExpect(jsonPath("$", hasSize(0)));
        list(customer).andExpect(jsonPath("$[0].postalCode").value("M5H 2N2"));
    }

    @Test
    void addressBookHasALimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            create(customer, address("M5H 2N2", false));
        }
        customer.perform(post("/api/v1/account/addresses").contentType(MediaType.APPLICATION_JSON)
                        .content(address("M5H 2N2", false)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LIMIT_REACHED"));
    }

    @Test
    void staffPermissionsDoNotApplyWithoutMultiFactorSignIn() throws Exception {
        String email = newEmail();
        Browser staff = new Browser(mvc);
        AuthTestSupport.register(staff, email);
        long id = AuthTestSupport.userId(jdbc, email);
        jdbc.sql("DELETE FROM user_role WHERE user_id = :id").param("id", id).update();
        jdbc.sql("INSERT INTO user_role (user_id, role_code) VALUES (:id, 'ADMIN')").param("id", id).update();
        AuthTestSupport.login(staff, email, AuthTestSupport.PASSWORD, false);

        staff.perform(get("/api/v1/auth/session")).andExpect(jsonPath("$.user.permissions", hasSize(0)));
        staff.perform(get("/api/v1/account/profile"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }
}
