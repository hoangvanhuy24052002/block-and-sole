package com.blockandsole.auth;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockandsole.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Production never starts on a database with demo accounts (Phase 17b). Rolled back after each test. */
@IntegrationTest
@Transactional
class DemoAccountGuardTest {

    @Autowired JdbcClient jdbc;

    private void account(String email, boolean verified) {
        jdbc.sql("""
                        INSERT INTO app_user (email, password_hash, first_name, last_name, email_verified_at, password_changed_at)
                        VALUES (:email, 'x', 'Demo', 'Person', CASE WHEN :verified THEN now() END, now())""")
                .param("email", email).param("verified", verified).update();
    }

    @Test
    void demoAccountsStopTheStartButAStrangersSignUpCannot() {
        DemoAccountGuard guard = new DemoAccountGuard(jdbc);
        account("demo.stranger@blockandsole.test", false);
        assertThatCode(guard::afterSingletonsInstantiated).doesNotThrowAnyException();
        account("demo.admin@blockandsole.test", true);
        assertThatThrownBy(guard::afterSingletonsInstantiated).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("1 demo account");
    }
}
