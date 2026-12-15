package com.blockandsole.customer;

import com.blockandsole.auth.AuthApi.ChangeEmailRequest;
import com.blockandsole.auth.AuthApi.ChangePasswordRequest;
import com.blockandsole.auth.AuthService;
import com.blockandsole.auth.CurrentUser;
import com.blockandsole.customer.AccountApi.AddressRequest;
import com.blockandsole.customer.AccountApi.AddressView;
import com.blockandsole.customer.AccountApi.ProfileRequest;
import com.blockandsole.customer.AccountApi.ProfileView;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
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

    AccountController(ProfileService profiles, AddressService addresses, AuthService auth) {
        this.profiles = profiles;
        this.addresses = addresses;
        this.auth = auth;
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
