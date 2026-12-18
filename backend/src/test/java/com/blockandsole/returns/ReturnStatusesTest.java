package com.blockandsole.returns;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReturnStatusesTest {

    @Test
    void aReturnMovesOnlyForward() {
        assertThat(ReturnStatuses.mayMove("REQUESTED", "APPROVED")).isTrue();
        assertThat(ReturnStatuses.mayMove("REQUESTED", "REJECTED")).isTrue();
        assertThat(ReturnStatuses.mayMove("APPROVED", "RECEIVED")).isTrue();
        assertThat(ReturnStatuses.mayMove("APPROVED", "REJECTED")).isTrue();
        assertThat(ReturnStatuses.mayMove("RECEIVED", "COMPLETED")).isTrue();
        assertThat(ReturnStatuses.mayMove("REQUESTED", "RECEIVED")).isFalse();
        assertThat(ReturnStatuses.mayMove("REQUESTED", "COMPLETED")).isFalse();
        assertThat(ReturnStatuses.mayMove("RECEIVED", "REJECTED")).isFalse();
        assertThat(ReturnStatuses.mayMove("COMPLETED", "REQUESTED")).isFalse();
        assertThat(ReturnStatuses.mayMove("REJECTED", "APPROVED")).isFalse();
    }
}
