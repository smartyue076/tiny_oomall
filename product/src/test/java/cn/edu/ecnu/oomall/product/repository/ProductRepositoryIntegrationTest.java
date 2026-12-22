package cn.edu.ecnu.oomall.product.repository;

import static org.assertj.core.api.Assertions.assertThat;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import cn.edu.ecnu.oomall.messaging.ProductChangedV1;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import cn.edu.ecnu.oomall.product.ProductApplication;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;

import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.product.service.ProductService;
import cn.edu.ecnu.oomall.product.service.OrderCanceledConsumer;
import cn.edu.ecnu.oomall.messaging.OrderCanceledV1;
import cn.edu.ecnu.oomall.product.web.DeductItemRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsRequest;
import cn.edu.ecnu.oomall.product.web.RestoreProductsRequest;

@SpringBootTest(classes = ProductApplication.class, properties = "rocketmq.initial-delay=3600000")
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

    @Autowired
    private ProductService service;

    @Autowired
    private StockOperationRepository operations;

    @Autowired
    private OrderCanceledConsumer consumer;

    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @Test
    void failedConsumptionCanRetryAndDuplicateDoesNotRestoreTwice() throws Exception {
        Product book = new Product(7L, "book", "description", 120L, 1);
        products.insert(book);
        products.updateStatus(book.getId(), ProductStatus.DRAFT, ProductStatus.ONLINE, Instant.now());
        OrderCanceledV1 event = new OrderCanceledV1("cancel-42", 1, Instant.now(), "42");
        assertThatThrownBy(() -> consumer.consume(event)).isInstanceOf(BusinessException.class);
        service.deductProducts(new DeductProductsRequest("42", "42", List.of(new DeductItemRequest(book.getId(), 1))));
        assertThat(service.snapshots(book.getId() - 1, 1).get(0).purchasable()).isFalse();
        consumer.consume(event);
        consumer.consume(event);
        assertThat(products.findById(book.getId()).orElseThrow().getStock()).isEqualTo(1);
        var snapshot = service.snapshots(book.getId() - 1, 1).get(0);
        assertThat(snapshot.aggregateVersion()).isEqualTo(4);
        assertThat(snapshot.purchasable()).isTrue();
        String eventId = "product-" + book.getId() + "-4";
        String json = jdbc.queryForObject("SELECT payload FROM event_publish_record WHERE event_id = ?",
                String.class, eventId);
        ProductChangedV1 change = mapper.readValue(json, ProductChangedV1.class);
        assertThat(change.eventId()).isEqualTo(eventId);
        assertThat(change.product()).isEqualTo(snapshot);
    }

    @Test
    void failedBatchRollsBackAndRestorationIsIdempotent() {
        Product first = new Product(7L, "book", "description", 120L, 2);
        Product second = new Product(7L, "pen", "description", 50L, 1);
        for (Product product : List.of(first, second)) {
            products.insert(product);
            products.updateStatus(product.getId(), ProductStatus.DRAFT, ProductStatus.ONLINE, Instant.now());
        }
        DeductItemRequest item = new DeductItemRequest(first.getId(), 2);
        DeductProductsRequest batch = new DeductProductsRequest("failed", "order1",
                List.of(item, new DeductItemRequest(second.getId(), 2)));
        assertThatThrownBy(() -> service.deductProducts(batch)).isInstanceOf(BusinessException.class);
        assertThat(products.findById(first.getId()).orElseThrow().getStock()).isEqualTo(2);
        assertThat(operations.existsByOperationId("failed")).isFalse();

        service.deductProducts(new DeductProductsRequest("deduct", "order2", List.of(item)));
        assertThat(products.findById(first.getId()).orElseThrow().getStock()).isZero();
        RestoreProductsRequest restore = new RestoreProductsRequest("restore", "deduct");
        service.restoreProducts(restore);
        assertThat(service.restoreProducts(restore).alreadyProcessed()).isTrue();
        assertThat(products.findById(first.getId()).orElseThrow().getStock()).isEqualTo(2);
        assertThat(operations.existsBySourceOperationId("deduct")).isTrue();
    }

    @Test
    void batchOnlyReturnsRequestedOnlineProducts() {
        Product online = new Product(1L, "book", "description", 100L, 2);
        Product draft = new Product(1L, "draft", "description", 200L, 1);
        products.insert(online);
        products.insert(draft);
        products.updateStatus(online.getId(), ProductStatus.DRAFT, ProductStatus.ONLINE, Instant.now());

        assertThat(products.findOnlineByIds(List.of(online.getId(), draft.getId(), Long.MAX_VALUE)))
                .singleElement().satisfies(product -> {
                    assertThat(product.getId()).isEqualTo(online.getId());
                    assertThat(product.getShopId()).isEqualTo(1L);
                    assertThat(product.getPrice()).isEqualTo(100L);
                    assertThat(product.getStock()).isEqualTo(2);
                });
    }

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
