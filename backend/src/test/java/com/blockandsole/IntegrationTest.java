package com.blockandsole;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Full application context against Testcontainers PostgreSQL and Redis. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"app.cookies.secure=false", "MAIL_TLS=false", "logging.structured.format.console=",
        "app.storage.local.root=target/test-media", "app.support.attachment-root=target/test-private", "app.mail.poller-enabled=false", "app.jobs.enabled=false",
        "app.mail.public-url=http://localhost:5173", "app.auth.mfa-encryption-key=ZGV2LW9ubHktbWZhLWtleS1ub3QtZm9yLXByb2R1Y3Q="})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public @interface IntegrationTest {
}
