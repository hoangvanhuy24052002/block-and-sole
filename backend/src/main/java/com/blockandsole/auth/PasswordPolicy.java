package com.blockandsole.auth;

import com.blockandsole.shared.error.Problems.FieldErrorDto;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Password rules (owner's choice, D21): 12 to 64 characters, no forced character types, and
 * refuse passwords that are common, built on a common word, contain the email name or use
 * very few different characters. BCrypt reads at most 72 bytes, so longer UTF-8 input is refused
 * rather than silently cut.
 */
@Component
class PasswordPolicy {

    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 64;
    static final int MAX_BYTES = 72;

    private final Set<String> blocked;

    PasswordPolicy() {
        ClassPathResource resource = new ClassPathResource("auth/common-passwords.txt");
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            blocked = reader.lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .map(line -> line.toLowerCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
        } catch (IOException e) {
            throw new UncheckedIOException("Password blocklist is missing", e);
        }
    }

    /** Returns the first broken rule for the {@code field}, or empty when the password is acceptable. */
    Optional<FieldErrorDto> check(String field, String password, String email) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return error(field, "TooShort", "Use at least " + MIN_LENGTH + " characters.");
        }
        if (password.codePointCount(0, password.length()) > MAX_LENGTH
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return error(field, "TooLong", "Use at most " + MAX_LENGTH + " characters.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        String core = lower.replaceAll("^[^\\p{L}]+|[^\\p{L}]+$", "");
        if (blocked.contains(lower) || blocked.contains(core) || blocked.contains(lower.replace(" ", ""))) {
            return error(field, "Common", "This password is too common. Choose something harder to guess.");
        }
        if (password.codePoints().distinct().count() < 5) {
            return error(field, "TooSimple", "Use more different characters.");
        }
        if (email != null) {
            String name = email.toLowerCase(Locale.ROOT);
            int at = name.indexOf('@');
            String local = at > 0 ? name.substring(0, at) : name;
            if (local.length() >= 4 && lower.contains(local)) {
                return error(field, "ContainsEmail", "Don't use your email address in your password.");
            }
        }
        return Optional.empty();
    }

    private static Optional<FieldErrorDto> error(String field, String code, String message) {
        return Optional.of(new FieldErrorDto(field, code, message));
    }
}
