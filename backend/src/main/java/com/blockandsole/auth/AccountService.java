package com.blockandsole.auth;

import com.blockandsole.shared.error.ApiException;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What other features may read or change about a user account. */
@Service
public class AccountService {

    public record AccountSummary(long id, String email, String firstName, String lastName, boolean emailVerified) {
    }

    private final UserRepository users;
    private final Clock clock;

    AccountService(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AccountSummary get(long userId) {
        return toSummary(users.findById(userId).orElseThrow(() -> ApiException.notFound("Account")));
    }

    @Transactional
    public AccountSummary rename(long userId, String firstName, String lastName) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("Account"));
        user.rename(firstName.strip(), lastName.strip(), clock.instant());
        return toSummary(user);
    }

    private static AccountSummary toSummary(User user) {
        return new AccountSummary(user.id(), user.email(), user.firstName(), user.lastName(), user.emailVerified());
    }
}
