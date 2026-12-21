package com.blockandsole.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request and response bodies of the auth API. Password rules are checked by {@link PasswordPolicy}. */
public final class AuthApi {

    private AuthApi() {
    }

    /** No control characters; names are shown in emails and the header. */
    static final String NAME_PATTERN = "^[^\\p{Cntrl}<>]+$";

    public record RegisterRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 200) String password,
            @NotBlank @Size(max = 60) @Pattern(regexp = NAME_PATTERN) String firstName,
            @NotBlank @Size(max = 60) @Pattern(regexp = NAME_PATTERN) String lastName,
            /** The unticked "Email me news and offers" box (D101). */ Boolean marketingOptIn) {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 254) String email,
            @NotBlank @Size(max = 200) String password,
            boolean rememberMe) {
    }

    public record TokenRequest(@NotBlank @Size(max = 100) String token) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email @Size(max = 254) String email) {
    }

    public record ResetPasswordRequest(
            @NotBlank @Size(max = 100) String token,
            @NotBlank @Size(max = 200) String password) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String newPassword) {
    }

    /** {@code user} is absent for anonymous visitors. */
    public record SessionView(boolean authenticated, UserView user) {
        static SessionView anonymous() {
            return new SessionView(false, null);
        }
    }

    /**
     * {@code mfa}: NOT_REQUIRED (no staff role), SETUP_REQUIRED or CODE_REQUIRED (staff permissions are held
     * back until the step is done), VERIFIED.
     */
    public record UserView(long id, String email, String firstName, String lastName, boolean emailVerified,
                           List<String> permissions, String mfa) {
    }

    /** Exactly one of the two codes. */
    public record MfaVerifyRequest(
            @Pattern(regexp = "^\\d{6}$", message = "Enter the 6-digit code.") String code,
            @Size(max = 20) String recoveryCode) {
    }

    public record MfaCodeRequest(@NotBlank @Pattern(regexp = "^\\d{6}$", message = "Enter the 6-digit code.") String code) {
    }

    /** {@code key} is the base32 secret for typing in by hand; {@code uri} is the QR code content. */
    public record MfaSetupView(String key, String uri) {
    }

    /** Shown once. {@code session} is the session with staff permissions. */
    public record RecoveryCodesView(List<String> codes, SessionView session) {
    }

    public record MfaStatusView(String mfa, boolean enrolled, int recoveryCodesLeft) {
    }

    public record ChangeEmailRequest(
            @NotBlank @Email @Size(max = 254) String newEmail,
            @NotBlank @Size(max = 200) String currentPassword) {
    }
}
