package com.blockandsole;

import com.blockandsole.auth.ShopSetupRunner;
import com.blockandsole.shared.config.ProductionGuard;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/** Accounts live in PostgreSQL ({@code auth}), so Spring's own generated user is switched off. */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class BlockAndSoleApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(BlockAndSoleApplication.class);
        app.addInitializers(new ProductionGuard());
        app.run(ShopSetupRunner.arguments(args));
    }
}
