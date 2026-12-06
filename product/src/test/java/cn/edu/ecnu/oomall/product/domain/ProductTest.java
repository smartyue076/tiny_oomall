package cn.edu.ecnu.oomall.product.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProductTest {

    @Test
    void newProductStartsAsDraft() {
        Product product = new Product(1L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);

        assertThat(product.getStatus()).isEqualTo(ProductStatus.DRAFT);
    }

    @Test
    void approvedProductCanBePutOnlineAndOffline() {
        Product product = new Product(1L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);

        product.approve(9L);
        product.online();
        product.offline();

        assertThat(product.getStatus()).isEqualTo(ProductStatus.OFFLINE);
    }

    @Test
    void productCannotGoOnlineBeforeApproval() {
        Product product = new Product(1L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);

        assertThatThrownBy(product::online)
                .isInstanceOf(IllegalStateException.class);
    }
}
