package com.blockandsole.customer;

import com.blockandsole.auth.AuthApi.ChangeEmailRequest;
import com.blockandsole.auth.AuthApi.ChangePasswordRequest;
import com.blockandsole.auth.AuthService;
import com.blockandsole.auth.CurrentUser;
import com.blockandsole.customer.AccountApi.AddressRequest;
import com.blockandsole.customer.AccountApi.AddressView;
import com.blockandsole.customer.AccountApi.DeleteAccountRequest;
import com.blockandsole.customer.AccountApi.DeletionView;
import com.blockandsole.customer.AccountApi.LanguageRequest;
import com.blockandsole.customer.AccountApi.PasswordRequest;
import com.blockandsole.customer.AccountApi.ProfileRequest;
import com.blockandsole.customer.AccountApi.ProfileView;
import io.swagger.v3.oas.annotations.tags.Tag;
import com.blockandsole.shared.i18n.Lang;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in customer's own account. Every call works on the session's user only. */
@RestController
@RequestMapping("/api/v1/account")
@PreAuthorize("hasAuthority('account.manage')")
@Tag(name = "Account")
class AccountController {

    private final ProfileService profiles;
    private final AddressService addresses;
    private final AuthService auth;
    private final AccountDataService data;
    private final AccountDeletionService deletion;
    private final java.time.Clock clock;

    AccountController(ProfileService profiles, AddressService addresses, AuthService auth, AccountDataService data,
                      AccountDeletionService deletion, java.time.Clock clock) {
        this.profiles = profiles;
        this.addresses = addresses;
        this.auth = auth;
        this.data = data;
        this.deletion = deletion;
        this.clock = clock;
    }

    /** Saves the language from the header and footer switch, so email follows it (D110). */
    @PutMapping("/language")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changeLanguage(@Valid @RequestBody LanguageRequest body) {
        auth.changeLanguage(CurrentUser.id(), Lang.of(body.locale()));
    }

    /** Download my data (D114): one JSON file, after the password. */
    @PostMapping("/data-export")
    ResponseEntity<Map<String, Object>> exportData(@Valid @RequestBody PasswordRequest body) {
        Map<String, Object> export = data.export(CurrentUser.id(), body.password());
        String day = java.time.LocalDate.ofInstant(clock.instant(), java.time.ZoneOffset.UTC).toString();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"block-and-sole-data-" + day + ".json\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(export);
    }

    /** Whether the account can be deleted now, and what stands in the way (D113). */
    @GetMapping("/deletion")
    DeletionView deletion() {
        AccountDeletionService.Blockers b = deletion.blockers(CurrentUser.id());
        return new DeletionView(!b.any(), b.staff(), b.orders(), b.returns());
    }

    /** Deletes the account at once and signs out everywhere (D113). */
    @PostMapping("/delete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAccount(@Valid @RequestBody DeleteAccountRequest body, HttpServletRequest request,
                       HttpServletResponse response) {
        long userId = CurrentUser.id();
        deletion.delete(userId, body.password(), body.confirm());
        auth.endAllSessions(userId, request, response);
    }

    @GetMapping("/profile")
    ProfileView profile() {
        return profiles.get(CurrentUser.id());
    }

    @PutMapping("/profile")
    ProfileView updateProfile(@Valid @RequestBody ProfileRequest body) {
        return profiles.update(CurrentUser.id(), body);
    }

    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        auth.changePassword(CurrentUser.id(), body, request);
    }

    @PostMapping("/email")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void changeEmail(@Valid @RequestBody ChangeEmailRequest body) {
        auth.requestEmailChange(CurrentUser.id(), body);
    }

    @GetMapping("/addresses")
    List<AddressView> addresses() {
        return addresses.list(CurrentUser.id());
    }

    @PostMapping("/addresses")
    @ResponseStatus(HttpStatus.CREATED)
    AddressView createAddress(@Valid @RequestBody AddressRequest body) {
        return addresses.create(CurrentUser.id(), body);
    }

    @PutMapping("/addresses/{id}")
    AddressView updateAddress(@PathVariable long id, @Valid @RequestBody AddressRequest body) {
        return addresses.update(CurrentUser.id(), id, body);
    }

    @PostMapping("/addresses/{id}/default")
    AddressView makeDefault(@PathVariable long id) {
        return addresses.makeDefault(CurrentUser.id(), id);
    }

    @DeleteMapping("/addresses/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteAddress(@PathVariable long id) {
        addresses.delete(CurrentUser.id(), id);
    }
}
