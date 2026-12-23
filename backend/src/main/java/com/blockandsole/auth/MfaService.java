package com.blockandsole.auth;

import com.blockandsole.auth.AuthApi.MfaSetupView;
import com.blockandsole.auth.AuthApi.MfaVerifyRequest;
import com.blockandsole.auth.AuthApi.RecoveryCodesView;
import com.blockandsole.auth.AuthApi.SessionView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Multi-factor sign-in for staff (D31): an authenticator app (TOTP) plus ten single-use recovery codes.
 * <ul>
 *   <li>Staff permissions reach the session only after a code from this session was accepted.</li>
 *   <li>A first set-up is allowed only within {@link #SETUP_WINDOW} of entering the password, so a stolen
 *       session cookie alone cannot attach the thief's authenticator to an account that has none yet.</li>
 *   <li>Replacing the authenticator needs a session that already passed MFA; the old one keeps working
 *       until a code from the new one is accepted.</li>
 * </ul>
 */
@Service
public class MfaService {

    private static final Logger log = LoggerFactory.getLogger(MfaService.class);

    /** Session attribute: epoch second of the last password sign-in. */
    static final String PASSWORD_AT = "auth.password-at";
    static final Duration SETUP_WINDOW = Duration.ofMinutes(10);
    static final Limit VERIFY_PER_USER = new Limit("mfa-verify", 10, Duration.ofMinutes(15));
    static final int RECOVERY_CODES = 10;
    static final String ISSUER = "Block & Sole";

    /** Lower-case letters and digits without 0, 1, i, l, o: easy to read and type. */
    private static final String CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final String TOO_MANY = "Too many codes were tried. Wait 15 minutes and try again.";

    enum MfaState { NOT_REQUIRED, SETUP_REQUIRED, CODE_REQUIRED, VERIFIED }

    private record Row(String secretCiphertext, String pendingSecretCiphertext, Long lastUsedStep, Timestamp lockedUntil) {
    }

    private final JdbcClient jdbc;
    private final SecretCipher cipher;
    private final AuthorityService authorities;
    private final SessionManager sessions;
    private final UserRepository users;
    private final AccountMailer mailer;
    private final RateLimiter limiter;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    MfaService(JdbcClient jdbc, SecretCipher cipher, AuthorityService authorities, SessionManager sessions,
               UserRepository users, AccountMailer mailer, RateLimiter limiter, Clock clock) {
        this.jdbc = jdbc;
        this.cipher = cipher;
        this.authorities = authorities;
        this.sessions = sessions;
        this.users = users;
        this.mailer = mailer;
        this.limiter = limiter;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- state

    MfaState state(long userId, boolean sessionVerified) {
        if (!authorities.isStaff(userId)) {
            return MfaState.NOT_REQUIRED;
        }
        if (sessionVerified) {
            return MfaState.VERIFIED;
        }
        return enrolled(userId) ? MfaState.CODE_REQUIRED : MfaState.SETUP_REQUIRED;
    }

    boolean enrolled(long userId) {
        return row(userId).map(r -> r.secretCiphertext() != null).orElse(false);
    }

    int recoveryCodesLeft(long userId) {
        return jdbc.sql("SELECT count(*) FROM user_recovery_code WHERE user_id = :id AND used_at IS NULL")
                .param("id", userId)
                .query(Integer.class)
                .single();
    }

    // ---------------------------------------------------------------- set-up

    /** Creates a new secret, waiting for confirmation. Returns what the authenticator app needs. */
    @Transactional
    public MfaSetupView startSetup(HttpServletRequest request) {
        AccountPrincipal principal = principal();
        requireStaff(principal.id());
        boolean replacing = enrolled(principal.id());
        if (replacing ? !principal.mfaVerified() : !passwordIsRecent(request)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, replacing
                    ? "Enter a code from your current authenticator first."
                    : "For your security, sign in again to set up two-step sign-in.");
        }
        byte[] secret = new byte[20];
        random.nextBytes(secret);
        Instant now = clock.instant();
        jdbc.sql("""
                        INSERT INTO user_mfa (user_id, pending_secret_ciphertext, pending_created_at, created_at, updated_at)
                        VALUES (:id, :secret, :now, :now, :now)
                        ON CONFLICT (user_id) DO UPDATE
                        SET pending_secret_ciphertext = EXCLUDED.pending_secret_ciphertext,
                            pending_created_at = EXCLUDED.pending_created_at, updated_at = EXCLUDED.updated_at
                        """)
                .param("id", principal.id())
                .param("secret", cipher.encrypt(secret))
                .param("now", Timestamp.from(now))
                .update();
        User user = users.findById(principal.id()).orElseThrow(() -> ApiException.notFound("Account"));
        String key = Totp.base32(secret);
        return new MfaSetupView(key, otpauthUri(user.email(), key));
    }

    /** Confirms the new authenticator with a code from it; returns new recovery codes, shown once. */
    @Transactional
    public RecoveryCodesView confirmSetup(String code, HttpServletRequest request, HttpServletResponse response) {
        AccountPrincipal principal = principal();
        requireStaff(principal.id());
        limiter.acquire(VERIFY_PER_USER, Long.toString(principal.id()), TOO_MANY);
        Row row = lockedRow(principal.id())
                .filter(r -> r.pendingSecretCiphertext() != null)
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "Start the set-up again."));
        byte[] secret = cipher.decrypt(row.pendingSecretCiphertext());
        OptionalLong step = Totp.verify(secret, code, clock.instant(), null);
        if (step.isEmpty()) {
            throw wrongCode("code");
        }
        boolean replaced = row.secretCiphertext() != null;
        Instant now = clock.instant();
        jdbc.sql("""
                        UPDATE user_mfa SET secret_ciphertext = pending_secret_ciphertext, confirmed_at = :now,
                            pending_secret_ciphertext = NULL, pending_created_at = NULL,
                            last_used_step = :step, updated_at = :now
                        WHERE user_id = :id
                        """)
                .param("id", principal.id())
                .param("step", step.getAsLong())
                .param("now", Timestamp.from(now))
                .update();
        limiter.reset(VERIFY_PER_USER, Long.toString(principal.id()));
        List<String> codes = replaceRecoveryCodes(principal.id());
        User user = users.findById(principal.id()).orElseThrow(() -> ApiException.notFound("Account"));
        mailer.mfaEnabled(user, replaced);
        SessionView view = elevate(user, request, response);
        log.info("Account {} {} its authenticator", user.id(), replaced ? "replaced" : "set up");
        return new RecoveryCodesView(codes, view);
    }

    // ---------------------------------------------------------------- verification at sign-in

    /** Accepts an authenticator code or a recovery code and gives the session its staff permissions. */
    @Transactional(noRollbackFor = ApiException.class)
    public SessionView verify(MfaVerifyRequest body, HttpServletRequest request, HttpServletResponse response) {
        AccountPrincipal principal = principal();
        requireStaff(principal.id());
        limiter.acquire(VERIFY_PER_USER, Long.toString(principal.id()), TOO_MANY);
        Row row = lockedRow(principal.id())
                .filter(r -> r.secretCiphertext() != null)
                .orElseThrow(() -> new ApiException(ErrorCode.CONFLICT, "Set up two-step sign-in first."));
        if (row.lockedUntil() != null && row.lockedUntil().toInstant().isAfter(clock.instant())) {
            throw new ApiException(ErrorCode.RATE_LIMITED, TOO_MANY);
        }
        User user = users.findById(principal.id()).orElseThrow(() -> ApiException.notFound("Account"));

        if (body.recoveryCode() != null && !body.recoveryCode().isBlank()) {
            int used = jdbc.sql("""
                            UPDATE user_recovery_code SET used_at = :now
                            WHERE user_id = :id AND code_hash = :hash AND used_at IS NULL
                            """)
                    .param("now", Timestamp.from(clock.instant()))
                    .param("id", principal.id())
                    .param("hash", TokenService.hash(normaliseRecoveryCode(body.recoveryCode())))
                    .update();
            if (used == 0) {
                countWrongCode(principal.id());
                throw wrongCode("recoveryCode");
            }
            mailer.recoveryCodeUsed(user, recoveryCodesLeft(user.id()));
            log.info("Account {} used a recovery code", user.id());
        } else {
            OptionalLong step = Totp.verify(cipher.decrypt(row.secretCiphertext()), body.code(), clock.instant(),
                    row.lastUsedStep());
            if (step.isEmpty()) {
                countWrongCode(principal.id());
                throw wrongCode("code");
            }
            jdbc.sql("UPDATE user_mfa SET last_used_step = :step, updated_at = :now WHERE user_id = :id")
                    .param("step", step.getAsLong())
                    .param("now", Timestamp.from(clock.instant()))
                    .param("id", principal.id())
                    .update();
        }
        limiter.reset(VERIFY_PER_USER, Long.toString(principal.id()));
        jdbc.sql("UPDATE user_mfa SET failed_codes = 0, locked_until = NULL WHERE user_id = :id")
                .param("id", principal.id()).update();
        return elevate(user, request, response);
    }

    /** The same limit as in Redis, kept in PostgreSQL: it must hold while Redis is down (D147). */
    private void countWrongCode(long userId) {
        jdbc.sql("""
                        UPDATE user_mfa SET
                            locked_until = CASE WHEN failed_codes + 1 >= :max THEN :until ELSE locked_until END,
                            failed_codes = CASE WHEN failed_codes + 1 >= :max THEN 0 ELSE failed_codes + 1 END
                        WHERE user_id = :id
                        """)
                .param("max", VERIFY_PER_USER.max())
                .param("until", Timestamp.from(clock.instant().plus(VERIFY_PER_USER.window())))
                .param("id", userId).update();
    }

    /** New recovery codes; the old ones stop working. Needs a session that passed MFA. */
    @Transactional
    public List<String> regenerateRecoveryCodes() {
        AccountPrincipal principal = principal();
        if (!principal.mfaVerified()) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Enter a code from your authenticator first.");
        }
        List<String> codes = replaceRecoveryCodes(principal.id());
        log.info("Account {} created new recovery codes", principal.id());
        return codes;
    }

    // ---------------------------------------------------------------- helpers

    private SessionView elevate(User user, HttpServletRequest request, HttpServletResponse response) {
        AccountPrincipal elevated = new AccountPrincipal(user.id(), user.firstName(), true);
        List<GrantedAuthority> granted = authorities.authoritiesFor(user.id(), user.emailVerified(), true);
        sessions.refresh(request, response, elevated, granted);
        // More permissions: give the session a new ID, as at sign-in.
        sessions.rotateSessionId(request);
        return AuthService.view(user, granted, MfaState.VERIFIED);
    }

    private List<String> replaceRecoveryCodes(long userId) {
        jdbc.sql("DELETE FROM user_recovery_code WHERE user_id = :id").param("id", userId).update();
        List<String> codes = new ArrayList<>();
        Instant now = clock.instant();
        while (codes.size() < RECOVERY_CODES) {
            StringBuilder code = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
            }
            String plain = code.substring(0, 5) + "-" + code.substring(5);
            if (codes.contains(plain)) {
                continue;
            }
            codes.add(plain);
            jdbc.sql("INSERT INTO user_recovery_code (user_id, code_hash, created_at) VALUES (:id, :hash, :now)")
                    .param("id", userId)
                    .param("hash", TokenService.hash(normaliseRecoveryCode(plain)))
                    .param("now", Timestamp.from(now))
                    .update();
        }
        return codes;
    }

    static String normaliseRecoveryCode(String code) {
        return code.toLowerCase(Locale.ROOT).replaceAll("[\\s-]", "");
    }

    private boolean passwordIsRecent(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        Object at = session == null ? null : session.getAttribute(PASSWORD_AT);
        return at instanceof Long seconds
                && Instant.ofEpochSecond(seconds).plus(SETUP_WINDOW).isAfter(clock.instant());
    }

    private Optional<Row> row(long userId) {
        return jdbc.sql("SELECT secret_ciphertext, pending_secret_ciphertext, last_used_step, locked_until FROM user_mfa WHERE user_id = :id")
                .param("id", userId)
                .query(Row.class)
                .optional();
    }

    private Optional<Row> lockedRow(long userId) {
        return jdbc.sql("""
                        SELECT secret_ciphertext, pending_secret_ciphertext, last_used_step, locked_until
                        FROM user_mfa WHERE user_id = :id FOR UPDATE
                        """)
                .param("id", userId)
                .query(Row.class)
                .optional();
    }

    private void requireStaff(long userId) {
        if (!authorities.isStaff(userId)) {
            throw new ApiException(ErrorCode.ACCESS_DENIED, "Two-step sign-in is for staff accounts.");
        }
    }

    private static AccountPrincipal principal() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AccountPrincipal principal) {
            return principal;
        }
        throw new ApiException(ErrorCode.UNAUTHENTICATED, "Sign in to continue.");
    }

    private static ApiException wrongCode(String field) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                List.of(new FieldErrorDto(field, "Incorrect", "That code didn't work. Check it and try again.")));
    }

    static String otpauthUri(String email, String key) {
        String issuer = URLEncoder.encode(ISSUER, StandardCharsets.UTF_8).replace("+", "%20");
        String label = issuer + ":" + URLEncoder.encode(email, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/" + label + "?secret=" + key + "&issuer=" + issuer
                + "&algorithm=SHA1&digits=" + Totp.DIGITS + "&period=" + Totp.PERIOD_SECONDS;
    }
}
