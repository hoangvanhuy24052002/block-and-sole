package com.blockandsole.settings;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The settings the admin Settings screen shows, with their group, kind and limits. A key not listed here
 * cannot be changed through the API. Secrets (payment, email, storage) are never settings: they live in
 * environment variables (spec section 14).
 */
final class SettingDefinitions {

    enum Kind { TEXT, LONG_TEXT, EMAIL, PHONE, URL, MONEY, INTEGER, READ_ONLY }

    record Definition(String key, String group, Kind kind, boolean required, int maxLength, BigDecimal min,
                      BigDecimal max) {

        /** Null when the value is valid; otherwise the message for the field. */
        String problem(String value) {
            String v = value == null ? "" : value.trim();
            if (kind == Kind.READ_ONLY) {
                return "This setting can't be changed here.";
            }
            if (v.isEmpty()) {
                return required ? "Enter a value." : null;
            }
            if (v.length() > maxLength) {
                return "Use at most " + maxLength + " characters.";
            }
            return switch (kind) {
                case EMAIL -> EMAIL_PATTERN.matcher(v).matches() ? null : "Enter an email address like name@example.com.";
                case PHONE -> PHONE_PATTERN.matcher(v).matches() ? null : "Enter a phone number with digits, spaces, + ( ) or -.";
                case URL -> URL_PATTERN.matcher(v).matches() ? null : "Enter a full address starting with https://.";
                case MONEY -> number(v, true);
                case INTEGER -> number(v, false);
                default -> v.contains("<") || v.contains(">") ? "Don't use < or > here." : null;
            };
        }

        private String number(String v, boolean money) {
            Pattern p = money ? MONEY_PATTERN : INTEGER_PATTERN;
            if (!p.matcher(v).matches()) {
                return money ? "Enter an amount like 9.99." : "Enter a whole number.";
            }
            BigDecimal n = new BigDecimal(v);
            if (n.compareTo(min) < 0 || n.compareTo(max) > 0) {
                return "Enter a number from " + min.toPlainString() + " to " + max.toPlainString() + ".";
            }
            return null;
        }

        /** The stored form: trimmed, money always with two decimals. */
        String normalise(String value) {
            String v = value == null ? "" : value.trim();
            if (kind == Kind.MONEY && !v.isEmpty()) {
                return new BigDecimal(v).setScale(2).toPlainString();
            }
            if (kind == Kind.INTEGER && !v.isEmpty()) {
                return new BigDecimal(v).toBigInteger().toString();
            }
            return v;
        }
    }

    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@<>]{1,64}@[^\\s@<>]+\\.[^\\s@<>]{2,}$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9+() .-]{7,25}$");
    private static final Pattern URL_PATTERN = Pattern.compile("^https://[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(/[^\\s<>\"]*)?$");
    private static final Pattern MONEY_PATTERN = Pattern.compile("^\\d{1,5}(\\.\\d{1,2})?$");
    private static final Pattern INTEGER_PATTERN = Pattern.compile("^\\d{1,4}$");

    static final List<Definition> ALL = List.of(
            text("store.name", "store", true, 60),
            text("store.slogan", "store", true, 80),
            text("store.announcement", "store", false, 140),
            text("store.slogan.fr", "store", false, 80),
            text("store.announcement.fr", "store", false, 140),
            new Definition("store.support-email", "store", Kind.EMAIL, true, 254, null, null),
            new Definition("store.phone", "store", Kind.PHONE, false, 25, null, null),
            new Definition("store.address", "store", Kind.LONG_TEXT, false, 200, null, null),
            text("store.tax-number", "store", true, 40),
            readOnly("store.country", "store"),
            readOnly("store.currency", "store"),
            readOnly("store.time-zone", "store"),
            money("shipping.standard-price", "999.99"),
            money("shipping.free-threshold", "9999.99"),
            money("shipping.express-price", "999.99"),
            money("shipping.pickup-price", "999.99"),
            new Definition("store.delivery-note", "delivery", Kind.LONG_TEXT, true, 200, null, null),
            new Definition("store.delivery-note.fr", "delivery", Kind.LONG_TEXT, false, 200, null, null),
            integer("returns.window-days", "returns", 0, 365),
            integer("inventory.low-stock-threshold", "inventory", 0, 999),
            integer("rewards.points-per-dollar.starter", "rewards", 0, 100),
            integer("rewards.points-per-dollar.street", "rewards", 0, 100),
            integer("rewards.points-per-dollar.gold", "rewards", 0, 100),
            integer("rewards.points-per-dollar.elite", "rewards", 0, 100),
            integer("rewards.spend.street", "rewards", 1, 9999),
            integer("rewards.spend.gold", "rewards", 1, 9999),
            integer("rewards.spend.elite", "rewards", 1, 9999),
            integer("rewards.redeem-points", "rewards", 100, 9999),
            new Definition("rewards.redeem-value", "rewards", Kind.MONEY, true, 8, new BigDecimal("0.01"), new BigDecimal("100")),
            integer("rewards.redeem-max-percent", "rewards", 0, 100),
            integer("rewards.bonus.signup", "rewards", 0, 9999),
            integer("rewards.bonus.birthday", "rewards", 0, 9999),
            integer("rewards.bonus.review", "rewards", 0, 9999),
            integer("rewards.bonus.review-monthly-limit", "rewards", 0, 31),
            integer("rewards.expiry-months", "rewards", 1, 120),
            integer("rewards.elite-early-release-minutes", "rewards", 0, 1440),
            url("social.instagram"),
            url("social.tiktok"),
            url("social.youtube"),
            url("social.facebook"),
            url("social.x"));

    static final Map<String, Definition> BY_KEY = ALL.stream()
            .collect(Collectors.toUnmodifiableMap(Definition::key, Function.identity()));

    private SettingDefinitions() {
    }

    static Optional<Definition> find(String key) {
        return Optional.ofNullable(BY_KEY.get(key));
    }

    private static Definition text(String key, String group, boolean required, int max) {
        return new Definition(key, group, Kind.TEXT, required, max, null, null);
    }

    private static Definition readOnly(String key, String group) {
        return new Definition(key, group, Kind.READ_ONLY, true, 100, null, null);
    }

    private static Definition money(String key, String max) {
        return new Definition(key, "delivery", Kind.MONEY, true, 8, BigDecimal.ZERO, new BigDecimal(max));
    }

    private static Definition integer(String key, String group, int min, int max) {
        return new Definition(key, group, Kind.INTEGER, true, 4, BigDecimal.valueOf(min), BigDecimal.valueOf(max));
    }

    private static Definition url(String key) {
        return new Definition(key, "social", Kind.URL, false, 300, null, null);
    }
}
