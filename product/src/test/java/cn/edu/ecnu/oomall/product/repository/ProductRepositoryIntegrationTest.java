package cn.edu.ecnu.oomall.product.repository;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import cn.edu.ecnu.oomall.product.ProductApplication;
import cn.edu.ecnu.oomall.product.domain.Product;

@SpringBootTest(classes = ProductApplication.class)
@Testcontainers
class ProductRepositoryIntegrationTest {

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("product")
            .withUsername("tiny_oomall")
            .withPassword("tiny_oomall");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
    }

    @Autowired
    private ProductRepository products;

    @Test
    void insertAssignsGeneratedIdAndFindByIdReadsPersistedProduct() {
        Product written = new Product(1L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);

        products.insert(written);

        Product read = products.findById(written.getId()).orElseThrow();
        assertThat(written.getId()).isPositive();
        assertThat(read.getName()).isEqualTo("Java 编程入门");
        assertThat(read.getPrice()).isEqualTo(5900L);
    }
}
