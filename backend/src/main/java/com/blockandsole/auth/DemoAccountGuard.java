package com.blockandsole.auth;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Stops a {@code prod} start, before it answers anyone, on a database that holds demo accounts: their password is known.
 * Only verified ones count. Nobody can receive email at a .test address, so a stranger who signs up with one cannot
 * stop the shop from starting.
 */
@Component
@Profile("prod")
class DemoAccountGuard implements SmartInitializingSingleton {

    private final JdbcClient jdbc;

    DemoAccountGuard(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterSingletonsInstantiated() {
        int demo = jdbc.sql("SELECT count(*) FROM app_user WHERE email LIKE 'demo.%@blockandsole.test' AND email_verified_at IS NOT NULL")
                .query(Integer.class).single();
        if (demo > 0) {
            throw new IllegalStateException("The shop will not start: this database holds " + demo
                    + " demo account(s) with a known password. Use a database that never ran the dev profile.");
        }
    }
}
