package com.blockandsole.shared.config;

import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.FrenchMessages;
import com.blockandsole.shared.error.Problems;
import com.blockandsole.shared.i18n.Lang;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.session.security.web.authentication.SpringSessionRememberMeServices;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

/**
 * Session-cookie security for a same-site single-page app.
 * <ul>
 *   <li>Sessions live in Redis (Spring Session); the cookie is HttpOnly, SameSite=Lax and Secure
 *       outside local development. No tokens are ever handed to JavaScript storage.</li>
 *   <li>CSRF uses a readable {@code XSRF-TOKEN} cookie that the SPA echoes in {@code X-XSRF-TOKEN}.
 *       The only planned exemption is the signature-verified payment webhook (Phase 5).</li>
 *   <li>Every endpoint is closed unless listed here. Features open their own public routes.</li>
 * </ul>
 */
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    /** For JSON answers: nothing may load, nothing may frame them (D119). */
    static final String API_CONTENT_SECURITY_POLICY = "default-src 'none'; frame-ancestors 'none'";

    private final ObjectMapper objectMapper;
    private final AppProperties properties;

    public SecurityConfig(ObjectMapper objectMapper, AppProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Bean
    CsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieCustomizer(cookie -> cookie
                .sameSite("Lax")
                .secure(properties.cookies().secure())
                .path("/"));
        return csrfRepository;
    }

    /** Where the signed-in user is kept: the HTTP session (in Redis), plus the request for this call. */
    @Bean
    SecurityContextRepository securityContextRepository(SignInCheck signInCheck) {
        return new DelegatingSecurityContextRepository(
                new RequestAttributeSecurityContextRepository(), new CheckedSessionContextRepository(signInCheck));
    }

    /**
     * The session cookie, written out here rather than in application.yml: Spring Boot 4 ignores
     * {@code server.servlet.session.cookie.*} whenever it is not running its own web server (MockMvc included), and
     * would then send a cookie that scripts can read (D131).
     */
    @Bean
    CookieSerializer sessionCookie() {
        DefaultCookieSerializer cookie = new DefaultCookieSerializer();
        cookie.setCookieName("BSSESSION");
        cookie.setUseHttpOnlyCookie(true);
        cookie.setUseSecureCookie(properties.cookies().secure());
        cookie.setSameSite("Lax");
        // "Keep me signed in": the sign-in code sets this request attribute and the cookie persists.
        cookie.setRememberMeRequestAttribute(SpringSessionRememberMeServices.REMEMBER_ME_LOGIN_ATTR);
        return cookie;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, CsrfTokenRepository csrfRepository,
                                            SecurityContextRepository contextRepository) throws Exception {
        http
                .securityContext(context -> context.securityContextRepository(contextRepository))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfRepository)
                        .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler())
                        // The only CSRF exemption: the payment webhook, whose signature is verified instead.
                        .ignoringRequestMatchers("/api/v1/payments/stripe/webhook",
                                // One-click unsubscribe from mail apps (RFC 8058, D102): the key in the link is the proof.
                                "/api/v1/email/one-click"))
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                // Security headers (D119). API answers are data, never pages: a policy that allows nothing. The shop's
                // own policy comes from nginx (frontend/security-headers.ts). HSTS is sent on HTTPS requests only.
                .headers(headers -> headers
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                PathPatternRequestMatcher.withDefaults().matcher("/api/**"),
                                new StaticHeadersWriter("Content-Security-Policy", API_CONTENT_SECURITY_POLICY))))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/v1/site", "/api/v1/navigation", "/api/v1/brands",
                                "/api/v1/size-chart", "/api/v1/products", "/api/v1/products/*",
                                "/api/v1/products/*/availability", "/api/v1/products/*/reviews", "/api/v1/products/*/release",
                                "/api/v1/releases", "/api/v1/search", "/api/v1/search/*",
                                "/api/v1/content/home", "/api/v1/content/faq", "/api/v1/content/footer",
                                "/api/v1/content/pages/*", "/api/v1/rewards/program", "/api/v1/stores", "/api/v1/stores/*",
                                "/api/v1/stores/*/stock", "/api/v1/support/contact-options").permitAll()
                        // The contact form works for guests; a signed-in customer's ticket goes to their account (D94).
                        .requestMatchers(HttpMethod.POST, "/api/v1/support/contact", "/api/v1/support/guest/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/email/subscribe", "/api/v1/email/confirm",
                                "/api/v1/email/unsubscribe", "/api/v1/email/unsubscribe/lookup", "/api/v1/email/one-click").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/email/c/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/media/**").permitAll()
                        // Page tags, sitemap and robots.txt for crawlers (D115).
                        .requestMatchers(HttpMethod.GET, "/api/v1/seo/**").permitAll()
                        // The bag works for guests too; the service picks the account bag or the cookie bag.
                        .requestMatchers("/api/v1/cart", "/api/v1/cart/**", "/api/v1/checkout", "/api/v1/checkout/**",
                                "/api/v1/orders/track", "/api/v1/orders/track/**", "/api/v1/gift-cards/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments/stripe/webhook").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/logout", "/api/v1/auth/verify-email", "/api/v1/auth/password/forgot",
                                "/api/v1/auth/password/reset", "/api/v1/auth/email/confirm",
                                "/api/v1/auth/invitations/accept").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, e) ->
                                writeProblem(request, response, Problems.of(ErrorCode.UNAUTHENTICATED, "Sign in to continue.")))
                        .accessDeniedHandler((request, response, e) -> writeProblem(request, response,
                                e instanceof CsrfException
                                        ? Problems.of(ErrorCode.CSRF_INVALID,
                                                "Your session security token is missing or expired. Reload the page and try again.")
                                        : Problems.of(ErrorCode.ACCESS_DENIED, "You do not have permission to do this."))));
        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        // Frontend and API are served from the same site, so CORS is closed unless origins are configured.
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.cors().allowedOrigins();
        if (origins != null && !origins.isEmpty()) {
            CorsConfiguration config = new CorsConfiguration();
            config.setAllowedOrigins(origins);
            config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE"));
            config.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN", "Idempotency-Key", "X-Request-Id"));
            config.setExposedHeaders(List.of("X-Request-Id"));
            config.setAllowCredentials(true);
            source.registerCorsConfiguration("/api/**", config);
        }
        return source;
    }

    private void writeProblem(HttpServletRequest request, HttpServletResponse response, ProblemDetail problem)
            throws IOException {
        FrenchMessages.translate(problem, Lang.ofHeader(request));
        response.setStatus(problem.getStatus());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    /**
     * CSRF handler for SPAs, as described in the Spring Security 6 reference ("Single-Page Applications").
     * BREACH protection stays on for tokens rendered server-side; the raw cookie value is accepted in the header.
     */
    static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {
        private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
        private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

        @Override
        public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
            xor.handle(request, response, csrfToken);
            // Load the deferred token so the XSRF-TOKEN cookie is written on every response.
            csrfToken.get();
        }

        @Override
        public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
            String header = request.getHeader(csrfToken.getHeaderName());
            return (StringUtils.hasText(header) ? plain : xor).resolveCsrfTokenValue(request, csrfToken);
        }
    }
}
