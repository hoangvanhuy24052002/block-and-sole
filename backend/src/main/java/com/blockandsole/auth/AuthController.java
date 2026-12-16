package com.blockandsole.auth;

import com.blockandsole.auth.AuthApi.ForgotPasswordRequest;
import com.blockandsole.auth.AuthApi.LoginRequest;
import com.blockandsole.auth.AuthApi.MfaCodeRequest;
import com.blockandsole.auth.AuthApi.MfaSetupView;
import com.blockandsole.auth.AuthApi.MfaStatusView;
import com.blockandsole.auth.AuthApi.MfaVerifyRequest;
import com.blockandsole.auth.AuthApi.RecoveryCodesView;
import com.blockandsole.auth.AuthApi.RegisterRequest;
import com.blockandsole.auth.AuthApi.ResetPasswordRequest;
import com.blockandsole.auth.AuthApi.SessionView;
import com.blockandsole.auth.AuthApi.TokenRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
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
    private final MfaService mfa;

    AuthController(AuthService auth, MfaService mfa) {
        this.auth = auth;
        this.mfa = mfa;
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

    @Operation(summary = "Confirm a new email address with the token sent to it.")
    @PostMapping("/email/confirm")
    SessionView confirmEmail(@Valid @RequestBody TokenRequest body, HttpServletRequest request,
                             HttpServletResponse response) {
        return auth.confirmEmailChange(body.token(), request, response);
    }

    // ---------------------------------------------------------------- staff two-step sign-in

    @Operation(summary = "Two-step sign-in state of the signed-in account.")
    @GetMapping("/mfa")
    ResponseEntity<MfaStatusView> mfaStatus() {
        long id = CurrentUser.id();
        MfaStatusView view = new MfaStatusView(mfa.state(id, CurrentUser.mfaVerified()).name(), mfa.enrolled(id),
                mfa.recoveryCodesLeft(id));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }

    @Operation(summary = "Start connecting an authenticator app (staff). Returns the key and QR content.")
    @PostMapping("/mfa/setup")
    ResponseEntity<MfaSetupView> startMfaSetup(HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mfa.startSetup(request));
    }

    @Operation(summary = "Confirm the authenticator with a code. Returns recovery codes, shown once.")
    @PostMapping("/mfa/setup/confirm")
    ResponseEntity<RecoveryCodesView> confirmMfaSetup(@Valid @RequestBody MfaCodeRequest body,
                                                      HttpServletRequest request, HttpServletResponse response) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(mfa.confirmSetup(body.code(), request, response));
    }

    @Operation(summary = "Enter an authenticator or recovery code to unlock staff permissions for this session.")
    @PostMapping("/mfa/verify")
    SessionView verifyMfa(@Valid @RequestBody MfaVerifyRequest body, HttpServletRequest request,
                          HttpServletResponse response) {
        return mfa.verify(body, request, response);
    }

    @Operation(summary = "Replace the recovery codes. Needs a session that passed two-step sign-in.")
    @PostMapping("/mfa/recovery-codes")
    ResponseEntity<List<String>> newRecoveryCodes() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(mfa.regenerateRecoveryCodes());
    }

    @Operation(summary = "Set a new password with the token from the reset email. Ends every session.")
    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void resetPassword(@Valid @RequestBody ResetPasswordRequest body) {
        auth.resetPassword(body.token(), body.password());
    }

    @Operation(summary = "Accept a staff invitation: choose a password with the token from the invitation email.")
    @PostMapping("/invitations/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void acceptInvitation(@Valid @RequestBody ResetPasswordRequest body) {
        auth.acceptInvitation(body.token(), body.password());
    }
}
