package com.blockandsole.shared.i18n;

import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The two customer languages (D110). The storefront sends {@code Accept-Language: fr-CA} on French pages; the
 * language is saved on accounts, orders, gift card purchases, support tickets and subscribers so email follows the
 * person, not the request that triggers it.
 */
public enum Lang {
    EN("en", Locale.forLanguageTag("en-CA")),
    FR("fr", Locale.forLanguageTag("fr-CA"));

    private static final DateTimeFormatter EN_DATE = DateTimeFormatter.ofPattern("MMMM d, yyyy", EN.locale);
    private static final DateTimeFormatter FR_DATE = DateTimeFormatter.ofPattern("d MMMM yyyy", FR.locale);
    private static final DateTimeFormatter EN_TIME = DateTimeFormatter.ofPattern("h:mm a", EN.locale);
    private static final DateTimeFormatter FR_TIME = DateTimeFormatter.ofPattern("H 'h' mm", FR.locale);

    private final String code;
    private final Locale locale;

    Lang(String code, Locale locale) {
        this.code = code;
        this.locale = locale;
    }

    /** The value stored in {@code locale} columns: {@code en} or {@code fr}. */
    public String code() {
        return code;
    }

    public Locale locale() {
        return locale;
    }

    public boolean fr() {
        return this == FR;
    }

    /** The English or French text. Keeps both versions of a sentence side by side where it is written. */
    public String t(String en, String fr) {
        return this == FR ? fr : en;
    }

    /**
     * SQL for a column that has optional French beside it in {@code <column>_fr} (D112): on French pages the French
     * when it is filled in, otherwise the English. {@code column} is always a fixed name in code, never input.
     */
    public String col(String column) {
        return this == EN ? column : "COALESCE(NULLIF(btrim(" + column + "_fr), ''), " + column + ")";
    }

    /** SQL that is true on a French page when {@code column} has no French, so the English is shown instead. */
    public String fellBack(String column) {
        return this == EN ? "FALSE" : "(NULLIF(btrim(" + column + "_fr), '') IS NULL AND " + column + " IS NOT NULL)";
    }

    /** The marker sent with content shown in English on a French page ({@code lang="en"}); null otherwise. */
    public static String marker(boolean fellBack) {
        return fellBack ? "en" : null;
    }

    /** A storefront path in this language: French pages live under {@code /fr} (D110). */
    public String path(String path) {
        if (this == EN) {
            return path;
        }
        return "/".equals(path) ? "/fr" : "/fr" + path;
    }

    /** Money as customers read it: {@code $1,234.50} or {@code 1 234,50 $}. */
    public String money(BigDecimal amount) {
        BigDecimal scaled = amount.setScale(2, RoundingMode.HALF_UP);
        if (this == EN) {
            return (scaled.signum() < 0 ? "-$" : "$") + new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.CANADA))
                    .format(scaled.abs());
        }
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(locale);
        symbols.setGroupingSeparator('\u00a0');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0.00", symbols).format(scaled) + "\u00a0$";
    }

    /** A date as customers read it: {@code March 4, 2027} or {@code 4 mars 2027}. */
    public String date(LocalDate date) {
        return (this == FR ? FR_DATE : EN_DATE).format(date);
    }

    /** A date and time in a zone: {@code March 4, 2027 at 10:00 AM} or {@code 4 mars 2027 à 10 h 00}. */
    public String dateTime(java.time.Instant instant, ZoneId zone) {
        ZonedDateTime at = instant.atZone(zone);
        return this == FR
                ? FR_DATE.format(at) + " à " + FR_TIME.format(at)
                : EN_DATE.format(at) + " at " + EN_TIME.format(at);
    }

    /** A stored code; anything unknown is English. */
    public static Lang of(String code) {
        return "fr".equalsIgnoreCase(code) ? FR : EN;
    }

    /** The language of the current request (its {@code Accept-Language}); English outside a request. */
    public static Lang ofRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return ofHeader(attributes.getRequest());
        }
        return EN;
    }

    public static Lang ofHeader(HttpServletRequest request) {
        String header = request.getHeader("Accept-Language");
        return header != null && header.strip().toLowerCase(Locale.ROOT).startsWith("fr") ? FR : EN;
    }
}
