package com.blockandsole.giftcard;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies for e-gift cards (Phase 10b). Codes are only ever sent by the browser, never returned. */
public final class GiftCardApi {

    private GiftCardApi() {
    }

    /** What the gift card page offers. Amounts are whole dollars (owner's choice). */
    public record Options(List<Integer> presets, int min, int max, boolean paymentsAvailable) {
    }

    /** Buying a card. Plain text only: names and message are refused if they contain {@code <} or {@code >}. */
    public record PurchaseRequest(@NotNull BigDecimal amount,
                                  @NotBlank @Size(max = 60) String recipientName,
                                  @NotBlank @Email @Size(max = 254) String recipientEmail,
                                  @NotBlank @Size(max = 60) String senderName,
                                  @Size(max = 300) String message,
                                  @NotBlank @Email @Size(max = 254) String buyerEmail) {
    }

    /** Payment can start; the browser mounts the payment form with {@code clientSecret}. */
    public record PurchaseStart(String purchaseNumber, String clientSecret, String publishableKey, BigDecimal amount,
                                String currency) {
    }

    /** {@code status}: AWAITING_PAYMENT or PAID. {@code recipientEmail} is masked (j•••@example.com). */
    public record PurchaseView(String purchaseNumber, String status, String paymentStatus, BigDecimal amount,
                               String currency, String recipientName, String recipientEmail, Instant paidAt) {
    }

    public record BalanceRequest(@NotBlank @Size(max = 40) String code) {
    }

    /** {@code status}: ACTIVE or DISABLED. */
    public record BalanceView(String last4, BigDecimal balance, String currency, String status) {
    }
}
