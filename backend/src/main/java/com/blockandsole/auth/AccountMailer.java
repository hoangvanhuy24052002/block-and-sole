package com.blockandsole.auth;

import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Account emails. Links carry the token in the URL fragment ({@code #token=...}): browsers never
 * send fragments to servers or in the Referer header, so tokens stay out of logs.
 */
@Component
class AccountMailer {

    private final OutboxService outbox;
    private final MailSettings settings;
    private final AuthProperties properties;

    AccountMailer(OutboxService outbox, MailSettings settings, AuthProperties properties) {
        this.outbox = outbox;
        this.settings = settings;
        this.properties = properties;
    }

    void verifyEmail(User user, String token) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "Confirm your email for Block & Sole",
                "Hi " + user.firstName() + ",",
                List.of("Welcome to Block & Sole. Confirm your email address to finish setting up your account."),
                "Confirm email",
                settings.link("/verify-email#token=" + token),
                "This link works once and expires in " + hours(properties.verifyTokenTtl().toHours())
                        + ". If you didn't create an account, you can ignore this email."));
    }

    void alreadyRegistered(User user) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "You already have a Block & Sole account",
                "Hi " + user.firstName() + ",",
                List.of("Someone tried to create a new Block & Sole account with this email address. "
                        + "You already have one, so nothing was changed.",
                        "If it was you, sign in instead. If you forgot your password, you can reset it from the sign-in page."),
                "Sign in",
                settings.link("/sign-in"),
                "If it wasn't you, you can ignore this email. Your account is safe."));
    }

    void passwordReset(User user, String token) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "Reset your Block & Sole password",
                "Hi " + user.firstName() + ",",
                List.of("We received a request to reset the password for your account."),
                "Choose a new password",
                settings.link("/reset-password#token=" + token),
                "This link works once and expires in " + properties.resetTokenTtl().toMinutes()
                        + " minutes. If you didn't ask for it, ignore this email and your password stays the same."));
    }

    void passwordChanged(User user) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "Your Block & Sole password was changed",
                "Hi " + user.firstName() + ",",
                List.of("The password for your Block & Sole account was just changed, and you were signed out "
                        + "on your other devices."),
                "Reset password",
                settings.link("/forgot-password"),
                "If you didn't make this change, reset your password now and contact us."));
    }

    void accountLocked(User user) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "Sign-in to your Block & Sole account was paused",
                "Hi " + user.firstName() + ",",
                List.of("There were several sign-in attempts with a wrong password for your account, so we paused "
                        + "sign-in for " + properties.lockoutDuration().toMinutes() + " minutes.",
                        "If this was you, wait and try again, or reset your password now."),
                "Reset password",
                settings.link("/forgot-password"),
                "If it wasn't you, resetting your password keeps your account safe."));
    }

    // ---------------------------------------------------------------- email address change

    void confirmNewEmail(User user, String newEmail, String token) {
        outbox.enqueueEmail(newEmail, new EmailContent(
                "Confirm your new email for Block & Sole",
                "Hi " + user.firstName() + ",",
                List.of("You asked to use this address for your Block & Sole account. Confirm it to make the change."),
                "Confirm new email",
                settings.link("/confirm-email#token=" + token),
                "This link works once and expires in " + hours(properties.emailChangeTtl().toHours())
                        + ". Until then you keep signing in with your current address."));
    }

    void emailChangeRequested(User user) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "A change of email was requested",
                "Hi " + user.firstName() + ",",
                List.of("Someone signed in to your Block & Sole account asked to move it to a new email address. "
                        + "We sent a confirmation link to that address. Nothing changes unless it is opened."),
                "Reset password",
                settings.link("/forgot-password"),
                "If this wasn't you, reset your password now: that also cancels the change."));
    }

    void emailInUse(String newEmail) {
        outbox.enqueueEmail(newEmail, new EmailContent(
                "This email already has a Block & Sole account",
                "Hello,",
                List.of("Someone asked to move another Block & Sole account to this email address. "
                        + "It already belongs to an account, so nothing was changed."),
                "Sign in",
                settings.link("/sign-in"),
                "If it wasn't you, you can ignore this email."));
    }

    void emailChanged(User user, String oldEmail) {
        outbox.enqueueEmail(oldEmail, new EmailContent(
                "Your Block & Sole email was changed",
                "Hi " + user.firstName() + ",",
                List.of("Your Block & Sole account now uses a new email address. Sign in with the new address from now on."),
                "Reset password",
                settings.link("/forgot-password"),
                "If you didn't make this change, reset your password with this address and contact customer support."));
    }

    // ---------------------------------------------------------------- staff two-step sign-in

    void mfaEnabled(User user, boolean replaced) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                replaced ? "Your authenticator app was replaced" : "Two-step sign-in is on",
                "Hi " + user.firstName() + ",",
                List.of(replaced
                        ? "A new authenticator app was connected to your Block & Sole staff account, and your old "
                                + "recovery codes stopped working."
                        : "Your Block & Sole staff account now asks for a code from your authenticator app at sign-in."),
                "Review security",
                settings.link("/account/security"),
                "If you didn't do this, reset your password and tell an administrator right away."));
    }

    void recoveryCodeUsed(User user, int left) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "A recovery code was used",
                "Hi " + user.firstName() + ",",
                List.of("Someone signed in to your Block & Sole staff account with a recovery code. "
                        + (left == 1 ? "1 code is" : left + " codes are") + " left.",
                        "If you lost your phone, connect a new authenticator app from the security page."),
                "Review security",
                settings.link("/account/security"),
                "If this wasn't you, reset your password and tell an administrator right away."));
    }

    // ---------------------------------------------------------------- staff invitations

    void staffInvitation(User user, String token, String invitedBy, String roleNames) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "You're invited to the Block & Sole staff area",
                "Hi " + user.firstName() + ",",
                List.of(invitedBy + " invited you to join Block & Sole as " + roleNames + ".",
                        "Choose a password to finish setting up your account. The first time you sign in, you'll "
                                + "connect an authenticator app for two-step sign-in."),
                "Accept invitation",
                settings.link("/accept-invitation#token=" + token),
                "This link works once and expires in " + properties.inviteTtl().toDays()
                        + " days. If you weren't expecting it, you can ignore this email."));
    }

    private static String hours(long hours) {
        return hours == 1 ? "1 hour" : hours + " hours";
    }
}
