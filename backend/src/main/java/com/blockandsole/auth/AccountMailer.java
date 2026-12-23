package com.blockandsole.auth;

import com.blockandsole.notification.EmailContent;
import com.blockandsole.notification.MailSettings;
import com.blockandsole.notification.OutboxService;
import com.blockandsole.shared.i18n.Lang;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Account emails, in the account's language (D110). Links carry the token in the URL fragment ({@code #token=...}):
 * browsers never send fragments to servers or in the Referer header, so tokens stay out of logs. Staff-only emails
 * (two-step sign-in, invitations) are English, like the admin.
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
        Lang l = user.lang();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("Confirm your email for Block & Sole", "Confirmez votre courriel pour Block & Sole"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("Welcome to Block & Sole. Confirm your email address to finish setting up your account.",
                        "Bienvenue chez Block & Sole. Confirmez votre adresse courriel pour terminer la création de votre compte.")),
                l.t("Confirm email", "Confirmer mon courriel"),
                settings.link(l, "/verify-email#token=" + token),
                l.t("This link works once and expires in " + hours(l, properties.verifyTokenTtl().toHours())
                                + ". If you didn't create an account, you can ignore this email.",
                        "Ce lien fonctionne une fois et expire dans " + hours(l, properties.verifyTokenTtl().toHours())
                                + ". Si vous n’avez pas créé de compte, ignorez ce courriel."),
                l));
    }

    void alreadyRegistered(User user) {
        Lang l = user.lang();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("You already have a Block & Sole account", "Vous avez déjà un compte Block & Sole"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("Someone tried to create a new Block & Sole account with this email address. "
                                + "You already have one, so nothing was changed.",
                                "Quelqu’un a tenté de créer un nouveau compte Block & Sole avec cette adresse courriel. "
                                + "Vous en avez déjà un, donc rien n’a changé."),
                        l.t("If it was you, sign in instead. If you forgot your password, you can reset it from the sign-in page.",
                                "Si c’était vous, connectez-vous plutôt. Si vous avez oublié votre mot de passe, "
                                + "vous pouvez le réinitialiser depuis la page de connexion.")),
                l.t("Sign in", "Se connecter"),
                settings.link(l, "/sign-in"),
                l.t("If it wasn't you, you can ignore this email. Your account is safe.",
                        "Si ce n’était pas vous, ignorez ce courriel. Votre compte est en sécurité."),
                l));
    }

    void passwordReset(User user, String token) {
        Lang l = user.lang();
        long minutes = properties.resetTokenTtl().toMinutes();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("Reset your Block & Sole password", "Réinitialisez votre mot de passe Block & Sole"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("We received a request to reset the password for your account.",
                        "Nous avons reçu une demande de réinitialisation du mot de passe de votre compte.")),
                l.t("Choose a new password", "Choisir un nouveau mot de passe"),
                settings.link(l, "/reset-password#token=" + token),
                l.t("This link works once and expires in " + minutes
                                + " minutes. If you didn't ask for it, ignore this email and your password stays the same.",
                        "Ce lien fonctionne une fois et expire dans " + minutes
                                + " minutes. Si vous n’avez rien demandé, ignorez ce courriel : votre mot de passe ne change pas."),
                l));
    }

    void passwordChanged(User user) {
        Lang l = user.lang();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("Your Block & Sole password was changed", "Votre mot de passe Block & Sole a été changé"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("The password for your Block & Sole account was just changed, and you were signed out "
                                + "on your other devices.",
                        "Le mot de passe de votre compte Block & Sole vient d’être changé, et vous avez été déconnecté "
                                + "de vos autres appareils.")),
                l.t("Reset password", "Réinitialiser le mot de passe"),
                settings.link(l, "/forgot-password"),
                l.t("If you didn't make this change, reset your password now and contact us.",
                        "Si vous n’avez pas fait ce changement, réinitialisez votre mot de passe maintenant et écrivez-nous."),
                l));
    }

    void accountLocked(User user) {
        Lang l = user.lang();
        long minutes = properties.lockoutDuration().toMinutes();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("Sign-in to your Block & Sole account was paused", "La connexion à votre compte Block & Sole est suspendue"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("There were several sign-in attempts with a wrong password for your account, so we paused "
                                + "sign-in for " + minutes + " minutes.",
                                "Plusieurs tentatives de connexion avec un mauvais mot de passe ont été faites sur votre compte; "
                                + "nous avons donc suspendu la connexion pendant " + minutes + " minutes."),
                        l.t("If this was you, wait and try again, or reset your password now.",
                                "Si c’était vous, patientez et réessayez, ou réinitialisez votre mot de passe maintenant.")),
                l.t("Reset password", "Réinitialiser le mot de passe"),
                settings.link(l, "/forgot-password"),
                l.t("If it wasn't you, resetting your password keeps your account safe.",
                        "Si ce n’était pas vous, réinitialiser votre mot de passe protège votre compte."),
                l));
    }

    // ---------------------------------------------------------------- email address change

    void confirmNewEmail(User user, String newEmail, String token) {
        Lang l = user.lang();
        String ttl = hours(l, properties.emailChangeTtl().toHours());
        outbox.enqueueEmail(newEmail, new EmailContent(
                l.t("Confirm your new email for Block & Sole", "Confirmez votre nouveau courriel pour Block & Sole"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("You asked to use this address for your Block & Sole account. Confirm it to make the change.",
                        "Vous avez demandé d’utiliser cette adresse pour votre compte Block & Sole. Confirmez-la pour faire le changement.")),
                l.t("Confirm new email", "Confirmer le nouveau courriel"),
                settings.link(l, "/confirm-email#token=" + token),
                l.t("This link works once and expires in " + ttl + ". Until then you keep signing in with your current address.",
                        "Ce lien fonctionne une fois et expire dans " + ttl
                                + ". D’ici là, continuez à vous connecter avec votre adresse actuelle."),
                l));
    }

    void emailChangeRequested(User user) {
        Lang l = user.lang();
        outbox.enqueueEmail(user.email(), new EmailContent(
                l.t("A change of email was requested", "Un changement de courriel a été demandé"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("Someone signed in to your Block & Sole account asked to move it to a new email address. "
                                + "We sent a confirmation link to that address. Nothing changes unless it is opened.",
                        "Une personne connectée à votre compte Block & Sole a demandé de le déplacer vers une nouvelle adresse. "
                                + "Nous avons envoyé un lien de confirmation à cette adresse. Rien ne change tant qu’il n’est pas ouvert.")),
                l.t("Reset password", "Réinitialiser le mot de passe"),
                settings.link(l, "/forgot-password"),
                l.t("If this wasn't you, reset your password now: that also cancels the change.",
                        "Si ce n’était pas vous, réinitialisez votre mot de passe maintenant : cela annule aussi le changement."),
                l));
    }

    void emailInUse(String newEmail) {
        Lang l = Lang.ofRequest();
        outbox.enqueueEmail(newEmail, new EmailContent(
                l.t("This email already has a Block & Sole account", "Cette adresse a déjà un compte Block & Sole"),
                l.t("Hello,", "Bonjour,"),
                List.of(l.t("Someone asked to move another Block & Sole account to this email address. "
                                + "It already belongs to an account, so nothing was changed.",
                        "Quelqu’un a demandé de déplacer un autre compte Block & Sole vers cette adresse. "
                                + "Elle appartient déjà à un compte, donc rien n’a changé.")),
                l.t("Sign in", "Se connecter"),
                settings.link(l, "/sign-in"),
                l.t("If it wasn't you, you can ignore this email.", "Si ce n’était pas vous, ignorez ce courriel."),
                l));
    }

    void emailChanged(User user, String oldEmail) {
        Lang l = user.lang();
        outbox.enqueueEmail(oldEmail, new EmailContent(
                l.t("Your Block & Sole email was changed", "Votre courriel Block & Sole a été changé"),
                EmailContent.hi(l, user.firstName()),
                List.of(l.t("Your Block & Sole account now uses a new email address. Sign in with the new address from now on.",
                        "Votre compte Block & Sole utilise maintenant une nouvelle adresse. Connectez-vous désormais avec celle-ci.")),
                l.t("Reset password", "Réinitialiser le mot de passe"),
                settings.link(l, "/forgot-password"),
                l.t("If you didn't make this change, reset your password with this address and contact customer support.",
                        "Si vous n’avez pas fait ce changement, réinitialisez votre mot de passe avec cette adresse et "
                                + "écrivez au service à la clientèle."),
                l));
    }

    /** Sent to the address the account used, once it is deleted (D113). Nothing personal is kept to send later. */
    void accountDeleted(String email, String firstName, Lang l) {
        outbox.enqueueEmail(email, new EmailContent(
                l.t("Your Block & Sole account was deleted", "Votre compte Block & Sole a été supprimé"),
                EmailContent.hi(l, firstName),
                List.of(l.t("Your account, saved addresses, wishlist, reminders, points and marketing choices are gone.",
                                "Votre compte, vos adresses, votre liste de souhaits, vos rappels, vos points et vos choix "
                                + "de courriels promotionnels ont été supprimés."),
                        l.t("We keep order, refund and return records for 7 years because tax law requires it, "
                                + "with your name and contact details removed.",
                                "Nous conservons les dossiers de commandes, de remboursements et de retours pendant 7 ans, "
                                + "comme l’exige la loi fiscale, sans votre nom ni vos coordonnées.")),
                null, null,
                l.t("If you didn't do this, reply to this email right away.",
                        "Si ce n’était pas vous, répondez à ce courriel immédiatement."),
                l));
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

    void mfaReset(User user) {
        outbox.enqueueEmail(user.email(), new EmailContent(
                "Two-step sign-in was reset",
                "Hi " + user.firstName() + ",",
                List.of("An administrator removed the authenticator app and recovery codes from your Block & Sole staff account.",
                        "Sign in with your password to connect a new authenticator app."),
                "Sign in",
                settings.link("/sign-in"),
                "If you didn't ask for this, reset your password and tell an administrator right away."));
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

    private static String hours(Lang l, long hours) {
        return hours == 1 ? l.t("1 hour", "1 heure") : hours + l.t(" hours", " heures");
    }
}
