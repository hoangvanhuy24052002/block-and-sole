package com.blockandsole.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.blockandsole.shared.error.Problems.FieldErrorDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    private String failure(String password, String email) {
        return policy.check("password", password, email).map(FieldErrorDto::code).orElse("OK");
    }

    @ParameterizedTest
    @CsvSource({
            "short-one,               TooShort",
            "Password2026!,           Common",
            "!!qwertyuiop12,          Common",
            "123456789012,            Common",
            "Block and Sole,          Common",
            "aaaaaaaaaaaabbbb,        TooSimple",
            "averystone-rocks-99,     ContainsEmail",
            "Quiet river stone 42,    OK",
            "fünf-schöne-Schuhe,      OK"
    })
    void appliesTheRules(String password, String expected) {
        assertThat(failure(password, "averystone@example.com")).isEqualTo(expected);
    }

    @Test
    void refusesPasswordsBcryptWouldCut() {
        assertThat(failure("x".repeat(30) + "Zyx-1234567890-abcdefghijklmnopqrstu", null)).isEqualTo("TooLong");
        // 20 four-byte characters are 80 bytes: under 64 characters but over BCrypt's 72-byte limit.
        assertThat(failure("👟".repeat(20) + "ab", null)).isEqualTo("TooLong");
    }
}
