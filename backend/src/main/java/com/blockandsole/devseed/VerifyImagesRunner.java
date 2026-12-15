package com.blockandsole.devseed;

import com.blockandsole.catalog.ImageVerifier;
import com.blockandsole.catalog.ImageVerifier.Problem;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Runs {@code verify-images} and exits: {@code ./mvnw spring-boot:run -Dspring-boot.run.arguments=--app.verify-images=true}.
 * Exit code 1 when any published colourway lacks a working primary image.
 */
@Component
@ConditionalOnProperty(name = "app.verify-images", havingValue = "true")
@Order(100)
class VerifyImagesRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(VerifyImagesRunner.class);

    private final ImageVerifier verifier;
    private final ApplicationContext context;

    VerifyImagesRunner(ImageVerifier verifier, ApplicationContext context) {
        this.verifier = verifier;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<Problem> problems = verifier.verify();
        problems.forEach(p -> log.error("verify-images: {}", p));
        log.info("verify-images: {} problem(s)", problems.size());
        int code = problems.isEmpty() ? 0 : 1;
        System.exit(SpringApplication.exit(context, (ExitCodeGenerator) () -> code));
    }
}
