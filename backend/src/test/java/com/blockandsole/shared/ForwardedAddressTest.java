package com.blockandsole.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockandsole.TestcontainersConfiguration;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Which address rate limits count (D124), on the real web server: MockMvc skips the part of Tomcat that
 * reads the proxy's headers, so only a real port shows whether the setting works.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"app.cookies.secure=false",
        "logging.structured.format.console=", "app.storage.local.root=target/test-media",
        "app.support.attachment-root=target/test-private", "app.mail.poller-enabled=false", "app.jobs.enabled=false",
        "app.mail.public-url=http://localhost:5173",
        "app.auth.mfa-encryption-key=ZGV2LW9ubHktbWZhLWtleS1ub3QtZm9yLXByb2R1Y3Q="})
@Import(TestcontainersConfiguration.class)
class ForwardedAddressTest {

    @Value("${local.server.port}") int port;
    @Autowired StringRedisTemplate redis;

    @Test
    void theAddressComesFromTheProxyNotFromTheVisitor() throws Exception {
        // The visitor sent "198.51.100.7"; the proxy (this test, on a private address) added the real one after it.
        signIn("198.51.100.7, 203.0.113.9");
        assertThat(counted("203.0.113.9")).isTrue();
        assertThat(counted("198.51.100.7")).isFalse();
        assertThat(counted("127.0.0.1")).isFalse();
    }

    @Test
    void aSecondPrivateProxyInFrontIsLookedThrough() throws Exception {
        // Production: visitor, then the HTTPS proxy, then nginx, both on the private container network.
        signIn("192.0.2.44, 203.0.113.10, 172.18.0.5");
        assertThat(counted("203.0.113.10")).isTrue();
        assertThat(counted("172.18.0.5")).isFalse();
        assertThat(counted("192.0.2.44")).isFalse();
    }

    /** MockMvc builds the session cookie differently from the real server, so its safety is checked here too. */
    @Test
    void theRealServersSessionCookieIsHiddenFromScripts() throws Exception {
        String email = "cookie-" + System.nanoTime() + "@example.com";
        String person = """
                {"email":"%s","password":"Quiet-river-stone-42","firstName":"Avery","lastName":"Stone"}""".formatted(email);
        assertThat(post("/api/v1/auth/register", person, "203.0.113.20").statusCode()).isEqualTo(202);
        HttpResponse<String> signedIn = post("/api/v1/auth/login", person, "203.0.113.20");
        assertThat(signedIn.statusCode()).isEqualTo(200);
        String cookie = signedIn.headers().allValues("Set-Cookie").stream().filter(c -> c.contains("SESSION="))
                .reduce((a, b) -> b).orElseThrow();
        assertThat(cookie).startsWith("BSSESSION=").contains("HttpOnly", "SameSite=Lax", "Path=/").doesNotContain("Secure");
    }

    private void signIn(String forwardedFor) throws Exception {
        HttpResponse<String> response = post("/api/v1/auth/login", """
                {"email":"nobody@example.com","password":"not-a-real-password","rememberMe":false}""", forwardedFor);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(401);
    }

    private HttpResponse<String> post(String path, String json, String forwardedFor) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .header("Cookie", "XSRF-TOKEN=test-token")
                .header("X-XSRF-TOKEN", "test-token")
                .header("X-Forwarded-For", forwardedFor)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    /** Whether the per-address sign-in limit counted this address (keys hold a SHA-256, see RateLimiter). */
    private boolean counted(String address) throws Exception {
        String hash = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8)));
        return Boolean.TRUE.equals(redis.hasKey("bs:rl:login-ip:" + hash));
    }
}
