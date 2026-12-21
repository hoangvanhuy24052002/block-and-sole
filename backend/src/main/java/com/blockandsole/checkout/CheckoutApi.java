package com.blockandsole.checkout;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of checkout. Totals are always worked out by the server. */
public final class CheckoutApi {

    private CheckoutApi() {
    }

    /** Shipping address; ignored for pickup. */
    public record AddressInput(@Size(max = 120) String line1, @Size(max = 120) String line2, @Size(max = 80) String city,
                               @Size(max = 2) String province, @Size(max = 10) String postalCode) {
    }

    /** Who, how and where. {@code storeId} is required for pickup. */
    public record CheckoutRequest(@NotBlank @Email @Size(max = 254) String email,
                                  @NotBlank @Size(max = 60) String firstName,
                                  @NotBlank @Size(max = 60) String lastName,
                                  @Size(max = 30) @Pattern(regexp = "^[0-9+() .-]*$") String phone,
                                  @NotNull @Pattern(regexp = "STANDARD|EXPRESS|PICKUP") String delivery,
                                  AddressInput address, Long storeId, @Size(max = 40) String giftCardCode,
                                  /** The unticked "Email me news and offers" box (D101). */ Boolean marketingOptIn) {
    }

    /** Delivery details only, for the order summary while the form is being filled in. */
    public record QuoteRequest(@NotNull @Pattern(regexp = "STANDARD|EXPRESS|PICKUP") String delivery, AddressInput address,
                               Long storeId, @Size(max = 40) String giftCardCode) {
    }

    /** A gift card paying part or all of the total, after tax: {@code applied} of its {@code balance}. */
    public record GiftCardView(String last4, BigDecimal balance, BigDecimal applied) {
    }

    public record TaxLine(String type, BigDecimal rate, BigDecimal amount) {
    }

    /**
     * The totals checkout will charge for this bag, delivery and destination. {@code discount} includes the
     * points: {@code rewardPoints} spent take off {@code rewardDiscount}. {@code shippingPerk}: the customer's
     * rewards level made delivery free.
     */
    public record QuoteView(BigDecimal subtotal, BigDecimal discount, String couponCode, BigDecimal shipping,
                            BigDecimal shippingDiscount, List<TaxLine> taxes, BigDecimal tax, BigDecimal total,
                            String taxProvince, String promotionName, BigDecimal promotionDiscount,
                            BigDecimal couponDiscount, GiftCardView giftCard, BigDecimal amountDue, int rewardPoints,
                            BigDecimal rewardDiscount, boolean shippingPerk) {
    }

    /**
     * Payment can start: the browser mounts Stripe's Payment Element with {@code clientSecret}, which is null when nothing is left to pay by card (a gift card paid it all: status CONFIRMED). */
    public record StartView(String orderNumber, String clientSecret, String publishableKey, BigDecimal total,
                            String currency, Instant expiresAt, String status, BigDecimal amountDue) {
    }

    /** Delivery options and stores for pickup, plus whether payments are set up. */
    public record OptionsView(boolean paymentsAvailable, BigDecimal standardPrice, BigDecimal freeThreshold,
                              BigDecimal expressPrice, List<Store> stores) {
    }

    public record Store(long id, String name, String city, String province) {
    }
}
