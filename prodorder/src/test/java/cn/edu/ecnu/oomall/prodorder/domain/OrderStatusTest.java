package cn.edu.ecnu.oomall.prodorder.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import org.junit.jupiter.api.Test;

class OrderStatusTest {
    @Test
    void onlyAllowTransitionsInOrderLifecycle() {
        Set<String> allowed = Set.of("PENDING_PAYMENT-PAID", "PENDING_PAYMENT-CANCELED",
                "PAID-SHIPPED", "SHIPPED-COMPLETED");
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(from.canChangeTo(to)).as("%s to %s", from, to)
                        .isEqualTo(allowed.contains(from + "-" + to));
            }
        }
    }
}
