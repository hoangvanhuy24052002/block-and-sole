package com.blockandsole.auth;

import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The store a staff member is assigned to (spec section 5: store staff handle pickup orders and look up
 * stock for their assigned store). Read on every request, so a new assignment applies at once.
 */
@Component
public class StaffScope {

    private final JdbcClient jdbc;

    StaffScope(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The assigned store of the signed-in user, if any. */
    @Transactional(readOnly = true)
    public Optional<Long> assignedStore(long userId) {
        return jdbc.sql("SELECT assigned_location_id FROM app_user WHERE id = :id AND assigned_location_id IS NOT NULL")
                .param("id", userId).query(Long.class).optional();
    }

    /**
     * Stock locations this user may look at: every location with {@code stock.manage}, otherwise only the
     * assigned store ({@code -1} when there is none, which matches nothing). Empty means no limit.
     */
    public Optional<Long> stockLimit() {
        if (CurrentUser.has("stock.manage")) {
            return Optional.empty();
        }
        return Optional.of(assignedStore(CurrentUser.id()).orElse(-1L));
    }
}
