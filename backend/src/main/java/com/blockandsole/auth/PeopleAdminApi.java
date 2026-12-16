package com.blockandsole.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Requests and responses of the staff and customer screens (spec section 14). */
public final class PeopleAdminApi {

    private PeopleAdminApi() {
    }

    public record Page<T>(List<T> items, int page, int pageSize, long total) {
    }

    public record Store(long id, String code, String name) {
    }

    public record Note(long id, String body, String author, Instant createdAt) {
    }

    // --- staff ----------------------------------------------------------------------------------

    /** {@code grantable}: the signed-in admin holds every permission of the role, so may give or take it. */
    public record RoleView(String code, String name, String description, List<String> permissions, boolean grantable) {
    }

    /** {@code twoStep}: an authenticator app is connected. {@code inviteExpiresAt} is set while an invitation is open. */
    public record StaffRow(long id, String firstName, String lastName, String email, String status, String statusReason,
                           List<String> roles, Store store, boolean twoStep, Instant lastLoginAt, Instant createdAt,
                           Instant inviteExpiresAt, boolean self, long version) {
    }

    public record InviteInput(
            @NotBlank @Email(message = "Enter a valid email address.") @Size(max = 254) String email,
            @NotBlank @Size(max = 60) String firstName,
            @NotBlank @Size(max = 60) String lastName,
            @NotEmpty(message = "Choose at least one role.") List<@NotBlank String> roles,
            Long storeId) {
    }

    public record StaffInput(@NotEmpty(message = "Choose at least one role.") List<@NotBlank String> roles,
                             Long storeId,
                             @NotNull @PositiveOrZero Long version) {
    }

    public record ReasonInput(@NotBlank(message = "Give a reason.") @Size(min = 3, max = 300) String reason) {
    }

    public record NoteInput(@NotBlank(message = "Write the note.") @Size(max = 1000) String body) {
    }

    // --- customers ------------------------------------------------------------------------------

    /** {@code spent}: paid orders minus refunds. */
    public record CustomerRow(long id, String firstName, String lastName, String email, String status,
                              boolean emailVerified, int orders, BigDecimal spent, Instant lastOrderAt, Instant createdAt) {
    }

    public record Address(String name, List<String> lines, String phone, boolean isDefault) {
    }

    public record CustomerOrder(String orderNumber, String status, String paymentStatus, BigDecimal total,
                                BigDecimal refundedTotal, Instant createdAt) {
    }

    public record CustomerView(long id, String firstName, String lastName, String email, String phone, String status,
                               String statusReason, Instant statusChangedAt, boolean emailVerified, Instant createdAt,
                               Instant lastLoginAt, int orders, BigDecimal spent, BigDecimal refunded,
                               List<Address> addresses, List<CustomerOrder> recentOrders, List<Note> notes,
                               boolean canSeeOrders) {
    }
}
