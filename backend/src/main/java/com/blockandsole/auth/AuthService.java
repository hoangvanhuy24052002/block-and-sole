package com.blockandsole.auth;

import com.blockandsole.auth.AuthApi.ChangeEmailRequest;
import com.blockandsole.auth.AuthApi.ChangePasswordRequest;
import com.blockandsole.auth.AuthApi.LoginRequest;
import com.blockandsole.auth.AuthApi.RegisterRequest;
import com.blockandsole.auth.AuthApi.SessionView;
import com.blockandsole.auth.AuthApi.UserView;
import com.blockandsole.auth.MfaService.MfaState;
import com.blockandsole.auth.TokenService.Purpose;
import com.blockandsole.auth.TokenService.ValidToken;
import com.blockandsole.rewards.RewardsService;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import com.blockandsole.shared.ratelimit.RateLimiter;
import com.blockandsole.shared.i18n.Lang;
import com.blockandsole.shared.ratelimit.RateLimiter.Limit;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registration, sign-in, email verification and passwords.
 * <p>
 * No response reveals whether an email address has an account: registration and "forgot password"
 * always answer the same way, and a wrong email costs the same password check as a wrong password.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    static final Limit LOGIN_PER_IP = new Limit("login-ip", 30, Duration.ofMinutes(15));
    static final Limit LOGIN_PER_EMAIL = new Limit("login-email", 10, Duration.ofMinutes(15));
    static final Limit REGISTER_PER_IP = new Limit("register-ip", 10, Duration.ofHours(1));
    static final Limit REGISTER_NOTICE_PER_EMAIL = new Limit("register-notice", 3, Duration.ofHours(1));
    static final Limit FORGOT_PER_IP = new Limit("forgot-ip", 10, Duration.ofMinutes(15));
    static final Limit FORGOT_PER_EMAIL = new Limit("forgot-email", 3, Duration.ofHours(1));
    static final Limit RESEND_PER_USER = new Limit("verify-resend", 3, Duration.ofHours(1));
    static final Limit CHANGE_PASSWORD_PER_USER = new Limit("password-change", 5, Duration.ofMinutes(15));
    static final Limit CHANGE_EMAIL_PER_USER = new Limit("email-change", 3, Duration.ofHours(1));
    static final Limit CONFIRM_PASSWORD_PER_USER = new Limit("password-confirm", 5, Duration.ofMinutes(15));

    private static final String TOO_MANY_SIGN_INS =
            "Too many sign-in attempts. Wait 15 minutes and try again, or reset your password.";
    private static final String WRONG_CREDENTIALS = "The email or password is incorrect.";

    private final com.blockandsole.campaign.SubscriptionService subscriptions;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final TokenService tokens;
    private final AuthorityService authorities;
    private final SessionManager sessions;
    private final AccountMailer mailer;
    private final RateLimiter limiter;
    private final AuthProperties properties;
    private final JdbcClient jdbc;
    private final MfaService mfa;
    private final Clock clock;
    private final RewardsService rewards;
    /** Compared against when the email is unknown, so both cases take the same time. */
    private final String dummyHash;

    AuthService(UserRepository users, PasswordEncoder encoder, PasswordPolicy policy, TokenService tokens,
                AuthorityService authorities, SessionManager sessions, AccountMailer mailer, RateLimiter limiter,
                AuthProperties properties, JdbcClient jdbc, MfaService mfa, Clock clock, RewardsService rewards,
                com.blockandsole.campaign.SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
        this.rewards = rewards;
        this.users = users;
        this.encoder = encoder;
        this.policy = policy;
        this.tokens = tokens;
        this.authorities = authorities;
        this.sessions = sessions;
        this.mailer = mailer;
        this.limiter = limiter;
        this.properties = properties;
        this.jdbc = jdbc;
        this.mfa = mfa;
        this.clock = clock;
        this.dummyHash = encoder.encode("timing-equaliser-not-a-real-password");
    }

    // ---------------------------------------------------------------- registration

    /** Creates a customer account, or emails the existing owner. The caller cannot tell which. */
    @Transactional
    public void register(RegisterRequest request, String clientIp) {
        limiter.acquire(REGISTER_PER_IP, clientIp,
                "Too many accounts were created from this connection. Try again later.");
        String email = normalise(request.email());
        policy.check("password", request.password(), email).ifPresent(AuthService::rejectField);

        Optional<User> existing = users.findByEmail(email);
        if (existing.isPresent()) {
            encoder.encode(request.password()); // same work as a new account
            if (limiter.tryAcquire(REGISTER_NOTICE_PER_EMAIL, email)) {
                mailer.alreadyRegistered(existing.get());
            }
            return;
        }

        Instant now = clock.instant();
        User user = new User(email, encoder.encode(request.password()),
                request.firstName().strip(), request.lastName().strip(), now);
        user.grantRole("CUSTOMER", now);
        // The language of the page they signed up on (D110); the header and footer switch changes it later.
        user.changeLanguage(com.blockandsole.shared.i18n.Lang.ofRequest(), now);
        users.saveAndFlush(user);
        jdbc.sql("INSERT INTO customer_profile (user_id, created_at, updated_at) VALUES (:id, :now, :now)")
                .param("id", user.id())
                .param("now", java.sql.Timestamp.from(now))
                .update();
        mailer.verifyEmail(user, tokens.issue(user.id(), Purpose.VERIFY_EMAIL, properties.verifyTokenTtl()));
        if (Boolean.TRUE.equals(request.marketingOptIn())) {
            // Sent only once the email is verified (D101).
            subscriptions.optIn(user.id(), java.util.Set.of(com.blockandsole.campaign.MarketingApi.Topic.NEWS),
                    com.blockandsole.campaign.MarketingApi.Source.REGISTRATION);
        }
        log.info("Account {} registered", user.id());
    }

    // ---------------------------------------------------------------- sign-in

    @Transactional(noRollbackFor = ApiException.class)
    public SessionView login(LoginRequest request, String clientIp, HttpServletRequest httpRequest,
                             HttpServletResponse httpResponse) {
        String email = normalise(request.email());
        limiter.acquire(LOGIN_PER_IP, clientIp, TOO_MANY_SIGN_INS);
        limiter.acquire(LOGIN_PER_EMAIL, email, TOO_MANY_SIGN_INS);

        Instant now = clock.instant();
        Optional<User> found = users.findByEmailForUpdate(email);
        if (found.isEmpty()) {
            encoder.matches(request.password(), dummyHash);
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, WRONG_CREDENTIALS);
        }
        User user = found.get();
        if (user.isLocked(now)) {
            // The same answer, after the same work, as for an address without an account: a different one would
            // tell a stranger that this account exists. Its owner has been told by email (D149).
            encoder.matches(request.password(), user.passwordHash());
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, WRONG_CREDENTIALS);
        }
        if (!encoder.matches(request.password(), user.passwordHash())) {
            if (user.recordFailedLogin(now, properties.lockoutThreshold(), properties.lockoutDuration())) {
                mailer.accountLocked(user);
                log.warn("Account {} paused after {} wrong passwords", user.id(), properties.lockoutThreshold());
            }
            throw new ApiException(ErrorCode.INVALID_CREDENTIALS, WRONG_CREDENTIALS);
        }
        if (user.status() != UserStatus.ACTIVE) {
            throw new ApiException(ErrorCode.ACCOUNT_DISABLED,
                    "This account can't be used right now. Contact customer support for help.");
        }
        if (encoder.upgradeEncoding(user.passwordHash())) {
            user.upgradePasswordHash(encoder.encode(request.password()));
        }
        user.recordLogin(now);
        limiter.reset(LOGIN_PER_EMAIL, email);

        List<GrantedAuthority> granted = authorities.authoritiesFor(user.id(), user.emailVerified(), false);
        sessions.signIn(httpRequest, httpResponse, principal(user), granted, request.rememberMe());
        log.info("Account {} signed in", user.id());
        return view(user, granted, mfa.state(user.id(), false));
    }

    public void logout(HttpServletRequest request, HttpServletResponse response) {
        sessions.signOut(request, response);
    }

    /** The current visitor. A session whose account is gone or no longer active is ended. */
    @Transactional(readOnly = true)
    public SessionView currentSession(HttpServletRequest request, HttpServletResponse response) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AccountPrincipal principal)) {
            return SessionView.anonymous();
        }
        Optional<User> user = users.findById(principal.id()).filter(u -> u.status() == UserStatus.ACTIVE);
        if (user.isEmpty()) {
            sessions.signOut(request, response);
            return SessionView.anonymous();
        }
        return view(user.get(), List.copyOf(authentication.getAuthorities()),
                mfa.state(principal.id(), principal.mfaVerified()));
    }

    // ---------------------------------------------------------------- email verification

    @Transactional
    public SessionView verifyEmail(String rawToken, HttpServletRequest request, HttpServletResponse response) {
        ValidToken token = tokens.findValid(rawToken, Purpose.VERIFY_EMAIL).orElseThrow(AuthService::linkInvalid);
        User user = users.findById(token.userId()).orElseThrow(AuthService::linkInvalid);
        boolean first = !user.emailVerified();
        user.markEmailVerified(clock.instant());
        tokens.retireAll(user.id(), Purpose.VERIFY_EMAIL);
        if (first) {
            emailFirstConfirmed(user);
        }
        log.info("Account {} verified its email", user.id());

        // If this browser is signed in as the same user, unlock the verified-only permissions now.
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && current.getPrincipal() instanceof AccountPrincipal principal
                && principal.id() == user.id()) {
            List<GrantedAuthority> granted = authorities.authoritiesFor(user.id(), true, principal.mfaVerified());
            sessions.refresh(request, response, principal, granted);
            return view(user, granted, mfa.state(user.id(), principal.mfaVerified()));
        }
        return currentSession(request, response);
    }

    @Transactional
    public void resendVerification(long userId) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (user.emailVerified()) {
            return;
        }
        limiter.acquire(RESEND_PER_USER, Long.toString(userId),
                "We already sent several emails. Check your spam folder, or try again in an hour.");
        mailer.verifyEmail(user, tokens.issue(user.id(), Purpose.VERIFY_EMAIL, properties.verifyTokenTtl()));
    }

    // ---------------------------------------------------------------- passwords

    /** Always succeeds from the caller's point of view. */
    @Transactional
    public void forgotPassword(String rawEmail, String clientIp) {
        limiter.acquire(FORGOT_PER_IP, clientIp, "Too many requests from this connection. Try again in 15 minutes.");
        String email = normalise(rawEmail);
        Optional<User> user = users.findByEmail(email).filter(u -> u.status() == UserStatus.ACTIVE);
        if (user.isEmpty() || !limiter.tryAcquire(FORGOT_PER_EMAIL, email)) {
            return;
        }
        mailer.passwordReset(user.get(),
                tokens.issue(user.get().id(), Purpose.RESET_PASSWORD, properties.resetTokenTtl()));
    }

    /** Sets a new password from an emailed link and signs the account out everywhere. */
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        ValidToken token = tokens.findValid(rawToken, Purpose.RESET_PASSWORD).orElseThrow(AuthService::linkInvalid);
        User user = users.findById(token.userId()).orElseThrow(AuthService::linkInvalid);
        policy.check("password", newPassword, user.email()).ifPresent(AuthService::rejectField);

        Instant now = clock.instant();
        user.changePassword(encoder.encode(newPassword), now);
        // Opening the link proves the person controls the inbox.
        boolean first = !user.emailVerified();
        user.markEmailVerified(now);
        if (first) {
            emailFirstConfirmed(user);
        }
        cancelTakeoverLinks(user);
        mailer.passwordChanged(user);
        sessions.endSessions(user.id(), null);
        log.info("Account {} reset its password", user.id());
    }

    /**
     * A staff member accepts the emailed invitation by choosing a password. The account becomes active;
     * two-step sign-in is set up at the first sign-in, as for every staff account.
     */
    @Transactional
    public void acceptInvitation(String rawToken, String newPassword) {
        ValidToken token = tokens.findValid(rawToken, Purpose.INVITE).orElseThrow(AuthService::linkInvalid);
        User user = users.findById(token.userId()).filter(u -> u.status() == UserStatus.INVITED)
                .orElseThrow(AuthService::linkInvalid);
        policy.check("password", newPassword, user.email()).ifPresent(AuthService::rejectField);
        user.acceptInvitation(encoder.encode(newPassword), clock.instant());
        tokens.retireAll(user.id(), Purpose.INVITE);
        log.info("Account {} accepted its staff invitation", user.id());
    }

    /** Changes the password of the signed-in user; other sessions end, this one gets a new ID. */
    @Transactional
    public void changePassword(long userId, ChangePasswordRequest request, HttpServletRequest httpRequest) {
        limiter.acquire(CHANGE_PASSWORD_PER_USER, Long.toString(userId),
                "Too many attempts. Wait 15 minutes and try again.");
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (!encoder.matches(request.currentPassword(), user.passwordHash())) {
            rejectField(new FieldErrorDto("currentPassword", "Incorrect", "Your current password is incorrect."));
        }
        if (request.currentPassword().equals(request.newPassword())) {
            rejectField(new FieldErrorDto("newPassword", "Unchanged", "Choose a password you haven't used here."));
        }
        policy.check("newPassword", request.newPassword(), user.email()).ifPresent(AuthService::rejectField);

        user.changePassword(encoder.encode(request.newPassword()), clock.instant());
        cancelTakeoverLinks(user);
        mailer.passwordChanged(user);
        // End the others first: Spring Session applies the new ID only when this request finishes,
        // so the session index still knows this session by its current ID.
        jakarta.servlet.http.HttpSession current = httpRequest.getSession(false);
        sessions.endSessions(user.id(), current);
        sessions.rotateSessionId(httpRequest);
        log.info("Account {} changed its password", user.id());
    }

    // ---------------------------------------------------------------- email address change

    /**
     * Sends a confirmation link to the new address; nothing changes until it is opened (D32). The answer
     * is the same whether or not the new address already has an account: that address gets a notice instead.
     */
    @Transactional
    public void requestEmailChange(long userId, ChangeEmailRequest request) {
        limiter.acquire(CHANGE_EMAIL_PER_USER, Long.toString(userId),
                "Too many email change requests. Try again in an hour.");
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (!encoder.matches(request.currentPassword(), user.passwordHash())) {
            rejectField(new FieldErrorDto("currentPassword", "Incorrect", "Your current password is incorrect."));
        }
        String newEmail = normalise(request.newEmail());
        if (newEmail.equals(user.email())) {
            rejectField(new FieldErrorDto("newEmail", "Unchanged", "This is already your email address."));
        }
        if (users.findByEmail(newEmail).isPresent()) {
            mailer.emailInUse(newEmail);
            log.info("Account {} asked to move to an address that has an account", userId);
            return;
        }
        String token = tokens.issue(user.id(), Purpose.CHANGE_EMAIL, properties.emailChangeTtl(), newEmail);
        mailer.confirmNewEmail(user, newEmail, token);
        mailer.emailChangeRequested(user);
        log.info("Account {} asked to change its email", userId);
    }

    /** Applies the change from the link sent to the new address. Works on any device. */
    @Transactional(noRollbackFor = ApiException.class)
    public SessionView confirmEmailChange(String rawToken, HttpServletRequest request, HttpServletResponse response) {
        ValidToken token = tokens.findValid(rawToken, Purpose.CHANGE_EMAIL).orElseThrow(AuthService::linkInvalid);
        User user = users.findById(token.userId()).orElseThrow(AuthService::linkInvalid);
        String newEmail = token.newEmail();
        cancelTakeoverLinks(user);
        if (users.findByEmail(newEmail).isPresent()) {
            throw new ApiException(ErrorCode.CONFLICT, "Another account now uses this email address.");
        }
        String oldEmail = user.email();
        boolean first = !user.emailVerified();
        try {
            user.changeEmail(newEmail, clock.instant());
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.CONFLICT, "Another account now uses this email address.");
        }
        if (first) {
            emailFirstConfirmed(user);
        } else {
            subscriptions.emailConfirmed(user.id());
        }
        mailer.emailChanged(user, oldEmail);
        log.info("Account {} changed its email", user.id());
        return currentSession(request, response);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * After a new password or a new email address, links sent earlier must not work any more: someone who knew
     * the old password, or reads the old inbox, could still take the account with them (D142).
     */
    private void cancelTakeoverLinks(User user) {
        tokens.retireAll(user.id(), Purpose.RESET_PASSWORD);
        tokens.retireAll(user.id(), Purpose.CHANGE_EMAIL);
    }

    /**
     * However the address was confirmed (link, password reset, new address): the sign-up bonus, earlier guest orders
     * with this email join the account (D79), and so does a newsletter sign-up made without the account (D147).
     */
    private void emailFirstConfirmed(User user) {
        users.flush();
        rewards.welcome(user.id(), user.email());
        subscriptions.emailConfirmed(user.id());
    }

    static String normalise(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    private static AccountPrincipal principal(User user) {
        return new AccountPrincipal(user.id(), user.firstName(), false);
    }

    static SessionView view(User user, List<? extends GrantedAuthority> granted, MfaState mfaState) {
        return new SessionView(true, new UserView(user.id(), user.email(), user.firstName(), user.lastName(),
                user.emailVerified(), granted.stream().map(GrantedAuthority::getAuthority).sorted().toList(),
                mfaState.name()));
    }

    private static ApiException linkInvalid() {
        return new ApiException(ErrorCode.TOKEN_INVALID,
                "This link has expired or was already used. Request a new one.");
    }

    // ---------------------------------------------------------------- language, data download and deletion

    /** Saves the language the person reads the store in; email and notifications follow it (D110). */
    @Transactional
    public void changeLanguage(long userId, Lang lang) {
        users.findById(userId).ifPresent(user -> user.changeLanguage(lang, clock.instant()));
        jdbc.sql("UPDATE subscriber SET locale = :l, updated_at = now() WHERE user_id = :u")
                .param("l", lang.code()).param("u", userId).update();
    }

    /** The language saved on the account; English for an unknown id. */
    @Transactional(readOnly = true)
    public Lang language(long userId) {
        return users.findById(userId).map(User::lang).orElse(Lang.EN);
    }

    /** Asks for the password again before a data download or account deletion (D113, D114). */
    @Transactional(readOnly = true)
    public void confirmPassword(long userId, String password) {
        Lang l = Lang.ofRequest();
        limiter.acquire(CONFIRM_PASSWORD_PER_USER, Long.toString(userId),
                l.t("Too many attempts. Wait 15 minutes and try again.", "Trop de tentatives. Attendez 15 minutes et réessayez."));
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        if (password == null || !encoder.matches(password, user.passwordHash())) {
            rejectField(new FieldErrorDto("password", "Incorrect",
                    l.t("Your password is incorrect.", "Votre mot de passe est incorrect.")));
        }
    }

    /** Whether the account belongs to staff: staff cannot delete themselves (D113). */
    @Transactional(readOnly = true)
    public boolean isStaff(long userId) {
        return users.findById(userId).map(u -> u.roles().stream().anyMatch(r -> !"CUSTOMER".equals(r))).orElse(false);
    }

    /** What the goodbye email needs, read before the account is emptied. */
    public record ClosedAccount(String email, String firstName, Lang lang) {
    }

    /**
     * The sign-in part of deleting an account (D113): the user row becomes an empty placeholder, tokens and two-step
     * secrets go, and a goodbye email is queued to the old address. Runs inside the caller's transaction, after the
     * caller removed or anonymised everything else; sessions end once it commits ({@link #endAllSessions}).
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ClosedAccount closeAccount(long userId) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        ClosedAccount closed = new ClosedAccount(user.email(), user.firstName(), user.lang());
        for (String table : List.of("user_token", "user_mfa", "user_recovery_code")) {
            jdbc.sql("DELETE FROM " + table + " WHERE user_id = :u").param("u", userId).update();
        }
        // A random password nobody knows (BCrypt reads at most 72 bytes), so the old one can never sign in again.
        user.anonymise(encoder.encode(java.util.UUID.randomUUID().toString()), clock.instant());
        users.saveAndFlush(user);
        mailer.accountDeleted(closed.email(), closed.firstName(), closed.lang());
        return closed;
    }

    /** Ends every session of the user, this one included, and clears this request's sign-in. */
    public void endAllSessions(long userId, HttpServletRequest request, HttpServletResponse response) {
        sessions.endSessions(userId, null);
        sessions.signOut(request, response);
    }

    private static void rejectField(FieldErrorDto error) {
        throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.", List.of(error));
    }
}
