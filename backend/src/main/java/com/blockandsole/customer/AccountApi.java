package com.blockandsole.customer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** Request and response bodies of {@code /api/v1/account}. */
public final class AccountApi {

    private AccountApi() {
    }

    static final String TEXT = "^[^\\p{Cntrl}<>]*$";
    static final String PHONE = "^$|^\\+?[0-9 ()\\-]{7,20}$";

    public record ProfileView(String email, boolean emailVerified, String firstName, String lastName, String phone,
                              LocalDate birthDate) {
    }

    public record ProfileRequest(
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String firstName,
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String lastName,
            @Size(max = 20) @Pattern(regexp = PHONE, message = "Enter a phone number with 7 to 20 digits.") String phone,
            @Past LocalDate birthDate) {
    }

    public record AddressRequest(
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String firstName,
            @NotBlank @Size(max = 60) @Pattern(regexp = TEXT) String lastName,
            @Size(max = 100) @Pattern(regexp = TEXT) String company,
            @NotBlank @Size(max = 120) @Pattern(regexp = TEXT) String line1,
            @Size(max = 120) @Pattern(regexp = TEXT) String line2,
            @NotBlank @Size(max = 80) @Pattern(regexp = TEXT) String city,
            @NotBlank @Pattern(regexp = "^(AB|BC|MB|NB|NL|NS|NT|NU|ON|PE|QC|SK|YT)$",
                    message = "Choose a province or territory.") String province,
            @NotBlank @Size(max = 10) String postalCode,
            @Size(max = 20) @Pattern(regexp = PHONE, message = "Enter a phone number with 7 to 20 digits.") String phone,
            boolean makeDefault) {
    }

    public record AddressView(long id, String firstName, String lastName, String company, String line1, String line2,
                              String city, String province, String postalCode, String country, String phone,
                              boolean isDefault) {
    }

    /** The language the person reads the store in (D110). */
    public record LanguageRequest(@NotBlank @Pattern(regexp = "en|fr") String locale) {
    }

    /** The password again, before a data download (D114). */
    public record PasswordRequest(@NotBlank @Size(max = 128) String password) {
    }

    /** The password again and the word DELETE (D113). */
    public record DeleteAccountRequest(@NotBlank @Size(max = 128) String password, @Size(max = 20) String confirm) {
    }

    /** What would stop the account being deleted now. */
    public record DeletionView(boolean allowed, boolean staff, java.util.List<String> orders, java.util.List<String> returns) {
    }
}
