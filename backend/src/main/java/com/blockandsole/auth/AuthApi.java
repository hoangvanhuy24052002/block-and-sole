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
            @NotBlank @Size(max = 60) @Pattern(regexp = NAME_PATTERN) String lastName) {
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

    public record UserView(long id, String email, String firstName, String lastName, boolean emailVerified,
                           List<String> permissions) {
    }
}
