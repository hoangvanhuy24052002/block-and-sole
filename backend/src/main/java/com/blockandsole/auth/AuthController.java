package com.blockandsole.auth;

import com.blockandsole.auth.AuthApi.ForgotPasswordRequest;
import com.blockandsole.auth.AuthApi.LoginRequest;
import com.blockandsole.auth.AuthApi.RegisterRequest;
import com.blockandsole.auth.AuthApi.ResetPasswordRequest;
import com.blockandsole.auth.AuthApi.SessionView;
import com.blockandsole.auth.AuthApi.TokenRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Auth")
class AuthController {

    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @Operation(summary = "Who is signed in. Always 200; anonymous visitors get authenticated=false.")
    @GetMapping("/session")
    ResponseEntity<SessionView> session(HttpServletRequest request, HttpServletResponse response) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(auth.currentSession(request, response));
    }

    @Operation(summary = "Create a customer account. Always 202, whether or not the email already has an account.")
    @PostMapping("/register")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void register(@Valid @RequestBody RegisterRequest body, HttpServletRequest request) {
        auth.register(body, request.getRemoteAddr());
    }

    @PostMapping("/login")
    SessionView login(@Valid @RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        return auth.login(body, request.getRemoteAddr(), request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response) {
        auth.logout(request, response);
    }

    @Operation(summary = "Confirm an email address with the token from the email link.")
    @PostMapping("/verify-email")
    SessionView verifyEmail(@Valid @RequestBody TokenRequest body, HttpServletRequest request,
                            HttpServletResponse response) {
        return auth.verifyEmail(body.token(), request, response);
    }

    @Operation(summary = "Send the verification email again to the signed-in user.")
    @PostMapping("/verify-email/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resendVerification() {
        auth.resendVerification(CurrentUser.id());
    }

    @Operation(summary = "Email a password reset link. Always 202.")
    @PostMapping("/password/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void forgotPassword(@Valid @RequestBody ForgotPasswordRequest body, HttpServletRequest request) {
        auth.forgotPassword(body.email(), request.getRemoteAddr());
    }

    @Operation(summary = "Set a new password with the token from the reset email. Ends every session.")
    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        auth.resetPassword(body.token(), body.password());
    }
}
