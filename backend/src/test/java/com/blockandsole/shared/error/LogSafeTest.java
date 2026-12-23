package com.blockandsole.shared.error;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Database errors quote what people typed; none of it may reach the logs (spec section 20). */
class LogSafeTest {

    @Test
    void aStackTraceKeepsThePlaceButNotTheValues() {
        var cause = new IllegalStateException("ERROR: null value in column \"city\"\n  Detail: Failing row contains (42, avery@example.com, Avery, 12 Main St).");
        var error = new RuntimeException("PreparedStatementCallback; Key (email)=(avery@example.com) already exists.", cause);

        String trace = LogSafe.trace(error);

        assertThat(trace).contains("RuntimeException", "Caused by", "LogSafeTest.java", "Key (email)=(…) already exists", "null value in column")
                .doesNotContain("avery@example.com").doesNotContain("12 Main St");
        assertThat(LogSafe.text(cause.getMessage())).doesNotContain("12 Main St");
    }
}
