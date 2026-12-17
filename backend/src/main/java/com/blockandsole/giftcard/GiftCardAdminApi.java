package com.blockandsole.giftcard;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Admin gift cards (needs {@code pricing.manage}). No response ever contains a code. */
public final class GiftCardAdminApi {

    private GiftCardAdminApi() {
    }

    public record Page<T>(List<T> items, int page, int pageSize, long total) {
    }

    /** {@code source}: PURCHASE, ADMIN or REISSUE. {@code status}: ACTIVE or DISABLED. */
    public record Row(long id, String last4, String status, String source, BigDecimal initialAmount, BigDecimal balance,
                      String recipientName, String recipientEmail, String purchaseNumber, Instant createdAt) {
    }

    /** One balance change. {@code kind}: ISSUE, REDEEM, RELEASE, REFUND, TRANSFER_OUT or TRANSFER_IN. */
    public record Entry(long id, String kind, BigDecimal amount, BigDecimal balanceAfter, String orderNumber, String note,
                        String by, Instant at) {
    }

    public record Detail(long id, String last4, String status, String statusReason, String source,
                         BigDecimal initialAmount, BigDecimal balance, String currency, String recipientName,
                         String recipientEmail, String senderName, String message, String purchaseNumber,
                         String buyerEmail, Long replacesId, String replacesLast4, Long replacedById,
                         String replacedByLast4, String createdBy, Instant createdAt, long version, List<Entry> ledger) {
    }

    /** Staff issue a card (customer service, goodwill, prizes). The code goes only to the recipient by email. */
    public record IssueInput(@NotNull @DecimalMin(value = "1.00", message = "Enter at least $1.00.")
                             @DecimalMax(value = "1000.00", message = "Enter at most $1,000.00.")
                             @Digits(integer = 4, fraction = 2) BigDecimal amount,
                             @NotBlank @Size(max = 60) String recipientName,
                             @NotBlank @Email @Size(max = 254) String recipientEmail,
                             @Size(max = 300) String message,
                             @NotBlank @Size(min = 3, max = 300) String reason) {
    }

    public record ReasonInput(@NotBlank @Size(min = 3, max = 300) String reason, @NotNull Long version) {
    }

    public record VersionInput(@NotNull Long version) {
    }

    /**
     * The recipient lost the email (or the code leaked): the old card is disabled and its whole balance moves
     * to a new card, emailed to {@code recipientEmail} (the same address when left blank).
     */
    public record ReissueInput(@Size(max = 60) String recipientName, @Email @Size(max = 254) String recipientEmail,
                               @NotBlank @Size(min = 3, max = 300) String reason, @NotNull Long version) {
    }

    /** Totals for the list header: cards still holding money and what they hold (a liability). */
    public record Summary(long activeCards, BigDecimal outstanding) {
    }
}
