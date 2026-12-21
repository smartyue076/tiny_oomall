package cn.edu.ecnu.oomall.product.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.service.ProductService;

class ProductControllerTest {

    @Test
    void briefsMarkSoldOutProductsUnavailable() {
        ProductService service = mock(ProductService.class);
        Product product = new Product(1L, "book", "description", 100L, 0);
        product.setId(2L);
        when(service.getOnlineProductsByIds(List.of(2L))).thenReturn(List.of(product));

        assertThat(new ProductController(service).briefs(List.of(2L)).data())
                .containsExactly(new ProductController.ProductBrief(2L, "book", 100L, false));
    }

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
