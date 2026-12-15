package com.blockandsole.customer;

import com.blockandsole.auth.AccountService;
import com.blockandsole.auth.AccountService.AccountSummary;
import com.blockandsole.customer.AccountApi.ProfileRequest;
import com.blockandsole.customer.AccountApi.ProfileView;
import com.blockandsole.shared.error.ApiException;
import com.blockandsole.shared.error.ErrorCode;
import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ProfileService {

    private static final LocalDate EARLIEST_BIRTH_DATE = LocalDate.of(1900, 1, 1);

    private final CustomerProfileRepository profiles;
    private final AccountService accounts;
    private final Clock clock;

    ProfileService(CustomerProfileRepository profiles, AccountService accounts, Clock clock) {
        this.profiles = profiles;
        this.accounts = accounts;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    ProfileView get(long userId) {
        AccountSummary account = accounts.get(userId);
        CustomerProfile profile = profiles.findById(userId).orElse(null);
        return view(account, profile);
    }

    @Transactional
    ProfileView update(long userId, ProfileRequest request) {
        if (request.birthDate() != null && request.birthDate().isBefore(EARLIEST_BIRTH_DATE)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Some fields are not valid.",
                    List.of(new FieldErrorDto("birthDate", "Range", "Enter a real date of birth.")));
        }
        Instant now = clock.instant();
        AccountSummary account = accounts.rename(userId, request.firstName(), request.lastName());
        CustomerProfile profile = profiles.findById(userId).orElseGet(() -> profiles.save(new CustomerProfile(userId, now)));
        profile.update(blankToNull(request.phone()), request.birthDate(), now);
        return view(account, profile);
    }

    private static ProfileView view(AccountSummary account, CustomerProfile profile) {
        return new ProfileView(account.email(), account.emailVerified(), account.firstName(), account.lastName(),
                profile == null ? null : profile.phone(), profile == null ? null : profile.birthDate());
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
