package com.blockandsole.auth;

import static com.blockandsole.auth.AuthTestSupport.PASSWORD;
import static com.blockandsole.auth.AuthTestSupport.newEmail;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.blockandsole.Browser;
import com.blockandsole.IntegrationTest;
import com.blockandsole.catalog.StarterCategories;
import com.blockandsole.shared.error.ApiException;
import jakarta.validation.Validator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/** Setting up a new shop from the server: first administrator and starter categories (Phase 17b). */
@IntegrationTest
class ShopSetupTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient jdbc;
    @Autowired FirstAdministratorService administrators;
    @Autowired StarterCategories categories;
    @Autowired Validator validator;
    @Autowired Environment env;
    @Autowired ApplicationContext context;

    List<Long> parked;

    /** Other test classes share this database: their administrators step aside and come back. */
    @BeforeEach
    void noAdministratorYet() {
        parked = jdbc.sql("""
                UPDATE app_user SET status = 'DISABLED' WHERE status = 'ACTIVE'
                    AND id IN (SELECT user_id FROM user_role WHERE role_code = 'ADMIN') RETURNING id""").query(Long.class).list();
    }

    @AfterEach
    void bringBack() {
        if (!parked.isEmpty()) {
            jdbc.sql("UPDATE app_user SET status = 'ACTIVE' WHERE id IN (:ids)").param("ids", parked).update();
        }
    }

    private int accept(String token) throws Exception {
        return new Browser(mvc).perform(post("/api/v1/auth/invitations/accept").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, PASSWORD))).andReturn().getResponse().getStatus();
    }

    private String status(long id) {
        return jdbc.sql("SELECT status FROM app_user WHERE id = :id").param("id", id).query(String.class).single();
    }

    @Test
    void theFirstAdministratorIsInvitedOnceAndTheCommandThenStopsWorking() throws Exception {
        String email = newEmail();
        long id = administrators.invite(" " + email.toUpperCase() + " ", "Avery", "Stone");
        assertThat(status(id)).isEqualTo("INVITED");
        assertThat(jdbc.sql("SELECT role_code FROM user_role WHERE user_id = :id").param("id", id).query(String.class).list())
                .containsExactly("ADMIN");
        String first = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "invited");

        // Asked again before accepting: a new link, and the old one stops working.
        assertThat(administrators.invite(email, "Avery", "Stone")).isEqualTo(id);
        String second = AuthTestSupport.tokenFromLatestEmail(jdbc, email, "invited");
        assertThat(second).isNotEqualTo(first);
        assertThat(accept(first)).isEqualTo(400);
        assertThat(accept(second)).isEqualTo(204);
        assertThat(status(id)).isEqualTo("ACTIVE");
        assertThat(jdbc.sql("SELECT count(*) FROM audit_log WHERE action = 'staff.first-admin' AND actor_id = :id")
                .param("id", id).query(Integer.class).single()).isEqualTo(2);

        assertThatThrownBy(() -> administrators.invite(newEmail(), "Someone", "Else")).isInstanceOf(ApiException.class)
                .hasMessageContaining("already has an administrator");
        jdbc.sql("UPDATE app_user SET status = 'DISABLED' WHERE id = :id").param("id", id).update();
    }

    @Test
    void aMistypedAddressStopsBeingAWayIn() throws Exception {
        String wrong = newEmail();
        long typo = administrators.invite(wrong, "Avery", "Stone");
        String token = AuthTestSupport.tokenFromLatestEmail(jdbc, wrong, "invited");
        long right = administrators.invite(newEmail(), "Avery", "Stone");
        assertThat(status(typo)).isEqualTo("DISABLED");
        assertThat(status(right)).isEqualTo("INVITED");
        assertThat(accept(token)).isEqualTo(400);
        // It was the right address after all: invited again.
        assertThat(administrators.invite(wrong, "Avery", "Stone")).isEqualTo(typo);
        assertThat(status(typo)).isEqualTo("INVITED");
        assertThat(status(right)).isEqualTo("DISABLED");
    }

    @Test
    void aCustomerAccountIsNeverTurnedIntoAnAdministrator() throws Exception {
        String email = newEmail();
        AuthTestSupport.signUpVerified(new Browser(mvc), jdbc, email);
        assertThatThrownBy(() -> administrators.invite(email, "Avery", "Stone")).isInstanceOf(ApiException.class)
                .hasMessageContaining("already uses this email");
    }

    @Test
    void twoCommandsAtOnceMakeOneAccount() throws Exception {
        String email = newEmail();
        Callable<Long> invite = () -> administrators.invite(email, "Avery", "Stone");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var results = pool.invokeAll(List.of(invite, invite));
            assertThat(results.get(0).get()).isEqualTo(results.get(1).get());
        }
        assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE email = :e").param("e", email).query(Integer.class).single())
                .isEqualTo(1);
    }

    @Test
    void theCommandChecksItsInputAndAddsCategoriesWithoutChangingAny() {
        ShopSetupRunner runner = new ShopSetupRunner(administrators, categories, validator, env, context);
        assertThat(runner.setUp(new ShopSetupRunner.Input("not-an-email", "Avery", null))).isEqualTo(1);

        categories.addMissing();
        jdbc.sql("UPDATE category SET name = 'Gents' WHERE path = 'men'").update();
        try {
            assertThat(runner.setUp(new ShopSetupRunner.Input(newEmail(), "Avery", "Stone"))).isZero();
            assertThat(jdbc.sql("SELECT name FROM category WHERE path = 'men'").query(String.class).single()).isEqualTo("Gents");
            assertThat(jdbc.sql("SELECT name_fr FROM category WHERE path = 'women/winter-boots'").query(String.class).single())
                    .isEqualTo("Bottes d’hiver");
            assertThat(categories.addMissing()).isZero();
        } finally {
            jdbc.sql("UPDATE category SET name = 'Men' WHERE path = 'men'").update();
        }
    }

    @Test
    void onlyTheSetUpCommandChangesHowTheAppStarts() {
        String[] normal = {"--server.port=9000"};
        assertThat(ShopSetupRunner.arguments(normal)).isSameAs(normal);
        assertThat(ShopSetupRunner.arguments(new String[] {"--app.setup.admin-email=a@example.com"}))
                .contains("--server.port=-1", "--app.jobs.enabled=false", "--app.mail.poller-enabled=false");
        assertThat(context.getBeanNamesForType(ShopSetupRunner.class)).isEmpty();
    }
}
