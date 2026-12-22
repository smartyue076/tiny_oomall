package cn.edu.ecnu.oomall.elasticsearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;

import cn.edu.ecnu.oomall.messaging.ProductChangedV1;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;

@Testcontainers
class ProductIndexIntegrationTest {
    @Container
    static final GenericContainer<?> elastic = new GenericContainer<>("docker.elastic.co/elasticsearch/elasticsearch:8.15.5")
            .withEnv("discovery.type", "single-node")
            .withEnv("xpack.security.enabled", "false")
            .withEnv("ES_JAVA_OPTS", "-Xms512m -Xmx512m")
            .withExposedPorts(9200)
            .waitingFor(Wait.forHttp("/").withStartupTimeout(Duration.ofMinutes(3)));

    @Test
    void searchAndRebuildWithDuplicateAndOutOfOrderEvents() {
        String url = "http://" + elastic.getHost() + ":" + elastic.getMappedPort(9200);
        RestClient http = RestClient.create(url);
        ProductIndex index = new ProductIndex(url);
        ProductChangedConsumer consumer = new ProductChangedConsumer(new ObjectMapper(), index);
        ProductSnapshot book = new ProductSnapshot(1, 7, "Java 编程入门", 120, true, 1);
        ProductSnapshot second = new ProductSnapshot(2, 8, "编程入门教程", 90, true, 1);
        ProductChangedV1 online = new ProductChangedV1("one", 1, Instant.now(), book);
        consumer.consume(online);
        consumer.consume(online);
        consumer.consume(new ProductChangedV1("two", 1, Instant.now(), second));
        http.post().uri("/tiny-products/_refresh").retrieve().toBodilessEntity();
        assertThat(index.search("编程", null, 0, 1).getTotalElements()).isEqualTo(2);
        assertThat(index.search("编程", null, 1, 1).getContent()).hasSize(1);
        assertThat(index.search("编程", 7L, 0, 10).getContent()).containsExactly(book);
        assertThat(index.search("钢笔", null, 0, 10)).isEmpty();

        ProductSnapshot offline = new ProductSnapshot(1, 7, book.name(), 120, false, 2);
        consumer.consume(new ProductChangedV1("three", 1, Instant.now(), offline));
        consumer.consume(online);
        http.post().uri("/tiny-products/_refresh").retrieve().toBodilessEntity();
        assertThat(index.search("编程", null, 0, 10).getContent()).containsExactly(second);

        ProductClient products = mock(ProductClient.class);
        when(products.snapshots(0)).thenReturn(List.of(offline));
        when(products.snapshots(1)).thenReturn(List.of(second));
        when(products.snapshots(2)).thenReturn(List.of());
        RebuildService service = new RebuildService(products, index, Runnable::run);
        String initial = http.get().uri("/_alias/tiny-products").retrieve().body(JsonNode.class).fieldNames().next();
        assertThat(service.get(service.start().taskId()).success()).isEqualTo(2);
        String current = http.get().uri("/_alias/tiny-products").retrieve().body(JsonNode.class).fieldNames().next();
        assertThat(current).isNotEqualTo(initial);
        http.delete().uri("/{index}", current).retrieve().toBodilessEntity();
        assertThat(service.get(service.start().taskId()).status()).isEqualTo("SUCCEEDED");
        assertThat(index.search("编程", null, 0, 10).getContent()).containsExactly(second);
        when(products.snapshots(1)).thenThrow(new RuntimeException("product unavailable"));
        assertThat(service.get(service.start().taskId()).status()).isEqualTo("FAILED");
        assertThat(index.search("编程", null, 0, 10).getContent()).containsExactly(second);
    }
}
