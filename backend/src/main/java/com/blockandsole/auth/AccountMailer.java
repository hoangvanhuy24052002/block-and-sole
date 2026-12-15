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

    private static String hours(long hours) {
        return hours == 1 ? "1 hour" : hours + " hours";
    }
}
