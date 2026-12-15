package com.blockandsole.customer;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Canadian postal codes: accepts any spacing and case, stores "A1A 1A1". Reused by checkout (Phase 5). */
public final class PostalCode {

    private static final Pattern VALID =
            Pattern.compile("^[ABCEGHJ-NPRSTVXY][0-9][ABCEGHJ-NPRSTV-Z] [0-9][ABCEGHJ-NPRSTV-Z][0-9]$");

    private PostalCode() {
    }

    public static Optional<String> normalise(String input) {
        if (input == null) {
            return Optional.empty();
        }
        String compact = input.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if (compact.length() != 6) {
            return Optional.empty();
        }
        String formatted = compact.substring(0, 3) + " " + compact.substring(3);
        return VALID.matcher(formatted).matches() ? Optional.of(formatted) : Optional.empty();
    }
}
