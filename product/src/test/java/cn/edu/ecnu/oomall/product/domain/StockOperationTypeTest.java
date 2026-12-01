package cn.edu.ecnu.oomall.product.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class StockOperationTypeTest {

    @Test
    void onlySupportsDeductAndRestore() {
        assertThat(StockOperationType.values())
                .containsExactly(StockOperationType.DEDUCT, StockOperationType.RESTORE);
    }
}
