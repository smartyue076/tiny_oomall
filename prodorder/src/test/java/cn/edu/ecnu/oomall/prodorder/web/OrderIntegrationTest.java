package cn.edu.ecnu.oomall.prodorder.web;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import cn.edu.ecnu.oomall.messaging.OrderTimeoutV1;
import cn.edu.ecnu.oomall.prodorder.service.OrderService;
import cn.edu.ecnu.oomall.prodorder.service.OrderTimeoutConsumer;

@SpringBootTest(properties = {"internal.service-token=test-token", "rocketmq.initial-delay=3600000",
        "rocketmq.consumer.auto-start=false", "stock.compensation.delay-ms=200"})
@AutoConfigureMockMvc
@Testcontainers
class OrderIntegrationTest {
    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");
    private static final ObjectMapper json = new ObjectMapper();
    private static final Cookie customer = new Cookie("JSESSIONID", "alice");
    private static final String ORDERS = "/api/orders";
    private static final String SHOP = "/api/shops/7/orders";
    private static final String BODY = """
            {"cartItemIds":[1,2],"addressId":3,"requestId":"first","message":"hello"}
            """;
    private static final Map<String, String> deductions = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> restorations = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static HttpServer server;
    private static volatile int secondShop;
    private static volatile boolean failRestore;
    private static volatile boolean delayDeduction;

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderService service;
    @Autowired OrderTimeoutConsumer timeouts;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/", OrderIntegrationTest::handle);
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        registry.add("customer-service.base-url", () -> url);
        registry.add("shop-service.base-url", () -> url);
        registry.add("product-service.base-url", () -> url);
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            var headers = exchange.getRequestHeaders();
            JsonNode body = json.readTree(exchange.getRequestBody());
            String data;
            if (path.equals("/api/auth/sessions/current")) {
                data = "JSESSIONID=alice".equals(headers.getFirst("Cookie")) ? "11" : "12";
            } else if (path.equals("/api/merchant/shop/detail")) {
                data = "owner".equals(headers.getFirst("X-Session-Id")) ? "{\"id\":7}" : "{\"id\":8}";
            } else if (path.equals("/api/internal/customers/11/addresses/3")
                    && "true".equals(headers.getFirst("X-Internal-Call"))) {
                data = """
                        {"consignee":"Alice","mobile":"13800000000","address":"Shanghai"}
                        """;
            } else if (!"test-token".equals(headers.getFirst("X-Internal-Service-Token"))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            } else if (path.endsWith("/cart/selections") && body.path("customerId").asLong() == 11) {
                data = """
                        [{"productId":20,"quantity":2},{"productId":21,"quantity":1}]
                        """;
            } else if (path.endsWith("/products/snapshots")) {
                data = """
                        [{"productId":21,"shopId":%d,"name":"pen","price":50,"stock":1},
                         {"productId":20,"shopId":7,"name":"book","price":120,"stock":2}]
                        """.formatted(secondShop);
            } else if (path.endsWith("/products/deduct")) {
                if (!deductions.isEmpty() || body.path("items").size() != 2
                        || body.path("items").get(0).path("quantity").asInt() != 2) {
                    exchange.sendResponseHeaders(409, -1);
                    return;
                }
                String orderSn = body.path("orderSn").asText();
                String operationId = body.path("operationId").asText();
                if (!operationId.equals("deduct-" + orderSn)) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                deductions.put(operationId, orderSn);
                if (delayDeduction) {
                    try {
                        Thread.sleep(3500);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                }
                data = "{}";
            } else if (path.endsWith("/products/restore") && deductions.containsKey(body.path("sourceOperationId").asText())) {
                if (failRestore) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                restorations.add(body.path("operationId").asText());
                data = "{}";
            } else {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            byte[] response = ("{\"code\":\"OK\",\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
        }
    }

    @BeforeEach
    void reset() {
        for (String table : new String[]{"order_item", "order_order", "stock_compensation_record"}) {
            jdbc.update("DELETE FROM " + table);
        }
        deductions.clear();
        restorations.clear();
        secondShop = 7;
        failRestore = false;
        delayDeduction = false;
    }

    @AfterAll
    static void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private MockHttpServletRequestBuilder create(String body) {
        return post(ORDERS).cookie(customer).contentType("application/json").content(body);
    }

    private String createOrder() throws Exception {
        String response = mvc.perform(create(BODY)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.productAmount").value(290))
                .andExpect(jsonPath("$.data.items[0].price").value(120))
                .andExpect(jsonPath("$.data.consignee").value("Alice"))
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"))
                .andReturn().getResponse().getContentAsString();
        return "/" + json.readTree(response).at("/data/id").asLong();
    }

    private void checkRows(int orders, int restored) {
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_order", Integer.class)).isEqualTo(orders);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item", Integer.class)).isEqualTo(2 * orders);
        if (orders > 0) {
            assertThat(restorations).hasSize(restored);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_order WHERE timeout_published_at IS NULL",
                Integer.class)).isEqualTo(orders);
    }

    private OrderTimeoutV1 timeout() {
        return jdbc.queryForObject("SELECT order_sn, created_at FROM order_order", (rs, row) -> {
            String sn = rs.getString("order_sn");
            return new OrderTimeoutV1("timeout-" + sn, 1, rs.getTimestamp("created_at").toInstant(), sn);
        });
    }

    @Test
    void createdOrderMatchesStoredOrder() {
        var first = service.create(11L, List.of(1L, 2L), 3L, "hello", "first");
        assertThat(first.order().id()).isNotNull();
        assertThat(first.order().createdAt()).isNotNull();
        assertThat(service.detail(11L, first.order().id()).order()).isEqualTo(first.order());
    }

    @Test
    void snapshotsReplayAndOwnership() throws Exception {
        String id = createOrder();
        assertThat(createOrder()).isEqualTo(id);
        mvc.perform(create(BODY.replace("hello", "other"))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.id").value(Long.parseLong(id.substring(1))))
                .andExpect(jsonPath("$.data.message").value("hello"));
        mvc.perform(get(ORDERS + id).cookie(customer)).andExpect(status().isOk());
        mvc.perform(get(ORDERS + id).cookie(new Cookie("JSESSIONID", "bob"))).andExpect(status().isNotFound());
        mvc.perform(get(ORDERS).cookie(customer).param("status", "PENDING_PAYMENT"))
                .andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(get(SHOP).header("X-Session-Id", "owner")).andExpect(jsonPath("$.data.totalElements").value(1));
        mvc.perform(get(ORDERS)).andExpect(status().isUnauthorized());
        checkRows(1, 0);
        assertThat(deductions).hasSize(1);
    }

    @Test
    void deductionTimeoutRestoresByOperationId() throws Exception {
        delayDeduction = true;
        mvc.perform(create(BODY)).andExpect(status().isServiceUnavailable());
        checkRows(0, 0);
        assertThat(deductions).hasSize(1);
        assertThat(restorations).containsExactly("restore-" + deductions.values().iterator().next());
    }

    @Test
    void rejectsClientPriceAndInvalidFilters() throws Exception {
        mvc.perform(create(BODY.replace("{", "{\"price\":1,"))).andExpect(status().isBadRequest());
        mvc.perform(get(ORDERS).cookie(customer).param("page", "-1")).andExpect(status().isBadRequest());
        mvc.perform(get(ORDERS).cookie(customer).param("begin", "2026-02-01T00:00:00Z")
                .param("end", "2026-01-01T00:00:00Z")).andExpect(status().isBadRequest());
        checkRows(0, 0);
        assertThat(deductions).isEmpty();
    }

    @Test
    void crossShopRejectedBeforeDeduction() throws Exception {
        secondShop = 8;
        mvc.perform(create(BODY)).andExpect(status().isBadRequest());
        checkRows(0, 0);
        assertThat(deductions).isEmpty();
    }

    @Test
    void paymentDeliveryAndReceipt() throws Exception {
        String id = createOrder();
        String deliver = SHOP + id + "/deliver";
        mvc.perform(put(ORDERS + id + "/confirm-payment").cookie(new Cookie("JSESSIONID", "bob")))
                .andExpect(status().isNotFound());
        mvc.perform(put(deliver).header("X-Session-Id", "owner")).andExpect(status().isConflict());
        for (int i = 0; i < 2; i++) {
            mvc.perform(put(ORDERS + id + "/confirm-payment").cookie(customer))
                    .andExpect(jsonPath("$.data.status").value("PAID"));
        }
        timeouts.consume(timeout());
        mvc.perform(put(ORDERS + id + "/cancel").cookie(customer)).andExpect(status().isConflict());
        mvc.perform(put(deliver).header("X-Session-Id", "other")).andExpect(status().isForbidden());
        mvc.perform(put(deliver).header("X-Session-Id", "owner")).andExpect(jsonPath("$.data.shippedAt").isNotEmpty());
        mvc.perform(put(ORDERS + id + "/confirm").cookie(customer))
                .andExpect(jsonPath("$.data.completedAt").isNotEmpty());
        assertThat(createOrder()).isEqualTo(id);
        mvc.perform(get(ORDERS + id).cookie(customer)).andExpect(jsonPath("$.data.status").value("COMPLETED"));
        checkRows(1, 0);
        assertThat(deductions).hasSize(1);
    }

    @Test
    void cancelOnlyOnceByOwner() throws Exception {
        String path = ORDERS + createOrder() + "/cancel";
        mvc.perform(put(path).cookie(new Cookie("JSESSIONID", "bob"))).andExpect(status().isNotFound());
        mvc.perform(put(path).cookie(customer)).andExpect(jsonPath("$.data.status").value("CANCELED"));
        mvc.perform(put(path).cookie(customer)).andExpect(status().isConflict());
        checkRows(1, 1);
        timeouts.consume(timeout());
        assertThat(restorations).containsExactly("restore-" + deductions.values().iterator().next());
    }

    @Test
    void customerCanRetryFailedRestoration() throws Exception {
        String path = ORDERS + createOrder();
        failRestore = true;
        mvc.perform(put(path + "/cancel").cookie(customer)).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STOCK_RESTORE_PENDING"));
        retryAsOwner(path);
    }

    @Test
    void failedTimeoutRestorationIsRetriedByScheduler() throws Exception {
        String path = ORDERS + createOrder();
        jdbc.update("UPDATE order_order SET payment_deadline = NOW() - INTERVAL 1 MINUTE");
        failRestore = true;
        timeouts.consume(timeout());
        failRestore = false;
        timeouts.consume(timeout());
        assertThat(restorations).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT next_retry_at >= created_at + INTERVAL 10 SECOND AND retry_count = 0
                FROM stock_compensation_record
                """, Boolean.class)).isTrue();
        retryDueAndAwaitSuccess();
        mvc.perform(get(path).cookie(customer)).andExpect(jsonPath("$.data.stockRestorePending").value(false));
    }

    private void retryDueAndAwaitSuccess() {
        jdbc.update("UPDATE stock_compensation_record SET next_retry_at = NOW(6)");
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_compensation_record", Integer.class))
                        .isZero());
        service.retryStockCompensation();
        assertThat(restorations).containsExactly("restore-" + deductions.values().iterator().next());
    }

    @Test
    void missingDeductionBacksOffWithoutBlockingOtherOrders() {
        deductions.put("deduct-ready", "ready");
        jdbc.update("""
                INSERT INTO stock_compensation_record (order_sn, next_retry_at)
                VALUES ('missing', NOW(6) - INTERVAL 1 MINUTE), ('ready', NOW(6))
                """);
        await().atMost(10, TimeUnit.SECONDS).untilAsserted(() -> {
            assertThat(jdbc.queryForList("SELECT order_sn FROM stock_compensation_record", String.class))
                    .containsExactly("missing");
            assertThat(jdbc.queryForObject("""
                    SELECT retry_count = 1 AND next_retry_at > NOW(6)
                    FROM stock_compensation_record WHERE order_sn = 'missing'
                    """, Boolean.class)).isTrue();
        });
        assertThat(restorations).containsExactly("restore-ready");
    }

    private void retryAsOwner(String path) throws Exception {
        mvc.perform(get(path).cookie(customer)).andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.stockRestorePending").value(true));
        failRestore = false;
        mvc.perform(put(path + "/cancel").cookie(new Cookie("JSESSIONID", "bob"))).andExpect(status().isNotFound());
        mvc.perform(put(path + "/cancel").cookie(customer)).andExpect(status().isOk());
        mvc.perform(get(path).cookie(customer)).andExpect(jsonPath("$.data.stockRestorePending").value(false));
        mvc.perform(put(path + "/cancel").cookie(customer)).andExpect(status().isConflict());
        assertThat(restorations).containsExactly("restore-" + deductions.values().iterator().next());
    }

    @Test
    void pendingOrderSurvivesBrokerOutageAndRoutesByTag() throws Exception {
        createOrder();
        RocketMqFixture.verifyRecovery(jdbc, deductions.values().iterator().next());
    }

    @Test
    void onlyExpiredPendingOrdersAreCanceled() throws Exception {
        String id = createOrder();
        var event = timeout();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM order_order WHERE timeout_published_at IS NULL
                AND payment_deadline = created_at + INTERVAL 30 MINUTE
                """, Integer.class)).isOne();
        timeouts.consume(event);
        mvc.perform(get(ORDERS + id).cookie(customer))
                .andExpect(jsonPath("$.data.status").value("PENDING_PAYMENT"));
        checkRows(1, 0);
        jdbc.update("UPDATE order_order SET payment_deadline = NOW() - INTERVAL 1 MINUTE");
        mvc.perform(put(ORDERS + id + "/confirm-payment").cookie(customer)).andExpect(status().isConflict());
        timeouts.consume(event);
        timeouts.consume(event);
        mvc.perform(put(ORDERS + id + "/cancel").cookie(customer)).andExpect(status().isConflict());
        checkRows(1, 1);
    }

    private void race(MockHttpServletRequestBuilder first, MockHttpServletRequestBuilder second,
                      int a, int b) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var left = pool.submit(() -> {
                start.await();
                return mvc.perform(first).andReturn().getResponse().getStatus();
            });
            var right = pool.submit(() -> {
                start.await();
                return mvc.perform(second).andReturn().getResponse().getStatus();
            });
            start.countDown();
            assertThat(new int[]{left.get(15, TimeUnit.SECONDS), right.get(15, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(a, b);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void lastStockAndConcurrentReplay() throws Exception {
        race(create(BODY), create(BODY), 201, 201);
        checkRows(1, 0);
        assertThat(deductions).hasSize(1);
        assertThat(restorations).isEmpty();
    }

    @Test
    void onlyOneRequestGetsLastStock() throws Exception {
        race(create(BODY), create(BODY.replace("first", "second")), 201, 409);
        checkRows(1, 0);
        assertThat(deductions).hasSize(1);
        assertThat(restorations).isEmpty();
    }

    @Test
    void paymentAndCancelCannotBothWin() throws Exception {
        String path = ORDERS + createOrder();
        race(put(path + "/confirm-payment").cookie(customer), put(path + "/cancel").cookie(customer), 200, 409);
        String status = jdbc.queryForObject("SELECT status FROM order_order", String.class);
        assertThat(status).isIn("CANCELED", "PAID");
        checkRows(1, "CANCELED".equals(status) ? 1 : 0);
    }

    @Test
    void failedItemWriteRollsBackBeforeStockDeduction() {
        jdbc.execute("ALTER TABLE order_item ADD CONSTRAINT fail_item CHECK (quantity = 0)");
        try {
            assertThatThrownBy(() -> mvc.perform(create(BODY))).hasRootCauseInstanceOf(java.sql.SQLException.class);
        } finally {
            jdbc.execute("ALTER TABLE order_item DROP CHECK fail_item");
        }
        checkRows(0, 0);
        assertThat(deductions).isEmpty();
        assertThat(restorations).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stock_compensation_record", Integer.class)).isZero();
    }

    @Test
    void failedCompensationAfterDeductionTimeoutIsRetriedWithoutOrder() throws Exception {
        delayDeduction = true;
        failRestore = true;
        mvc.perform(create(BODY)).andExpect(status().isServiceUnavailable());
        checkRows(0, 0);
        assertThat(deductions).hasSize(1);
        assertThat(restorations).isEmpty();
        assertThat(jdbc.queryForObject("SELECT order_sn FROM stock_compensation_record", String.class))
                .isEqualTo(deductions.values().iterator().next());
        failRestore = false;
        retryDueAndAwaitSuccess();
    }
}
