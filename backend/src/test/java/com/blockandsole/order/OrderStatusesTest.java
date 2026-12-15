package com.blockandsole.order;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OrderStatusesTest {

    @Test
    void orderStatusesOnlyMoveForward() {
        assertThat(OrderStatuses.orderMayMove("AWAITING_PAYMENT", "CONFIRMED")).isTrue();
        assertThat(OrderStatuses.orderMayMove("EXPIRED", "CONFIRMED")).isTrue();
        assertThat(OrderStatuses.orderMayMove("PACKED", "CANCELLED")).isFalse(); // cancellation only until packed
        assertThat(OrderStatuses.orderMayMove("DELIVERED", "SHIPPED")).isFalse();
        assertThat(OrderStatuses.orderMayMove("CANCELLED", "CONFIRMED")).isFalse();
        assertThat(OrderStatuses.orderMayMove("AWAITING_PAYMENT", "SHIPPED")).isFalse();
    }

    @Test
    void paymentStatusesFollowTheMoney() {
        assertThat(OrderStatuses.paymentMayMove("PENDING", "PAID")).isTrue();
        assertThat(OrderStatuses.paymentMayMove("FAILED", "PAID")).isTrue();
        assertThat(OrderStatuses.paymentMayMove("PAID", "PENDING")).isFalse();
        assertThat(OrderStatuses.paymentMayMove("REFUNDED", "PAID")).isFalse();
        assertThat(OrderStatuses.paymentMayMove("PENDING", "REFUNDED")).isFalse();
    }
}
