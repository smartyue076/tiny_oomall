package cn.edu.ecnu.oomall.product.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import cn.edu.ecnu.oomall.product.domain.Product;

class ProductControllerTest {

    @Test
    void publicViewDoesNotExposeAuditFields() {
        Product product = new Product(1L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);
        product.setId(10L);

        PublicProductView view = PublicProductView.of(product);

        assertThat(view.id()).isEqualTo(10L);
        assertThat(view.name()).isEqualTo("Java 编程入门");
        assertThat(view.price()).isEqualTo(5900L);
    }
}
