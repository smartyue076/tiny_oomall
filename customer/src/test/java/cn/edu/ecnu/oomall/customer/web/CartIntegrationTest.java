package cn.edu.ecnu.oomall.customer.web;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.customer.repository.CartRepository;
import cn.edu.ecnu.oomall.customer.service.CartService;

@SpringBootTest(properties = "internal.service-token=test-token")
@AutoConfigureMockMvc
@Testcontainers
class CartIntegrationTest {
    private static final String ITEMS = "/api/cart/items";
    private static final String SELECT = "/api/internal/cart/selections";
    private static final String ADD = "{\"productId\":2,\"quantity\":2}";
    private static final String AVAILABLE =
            "[{\"productId\":2,\"name\":\"book\",\"currentPrice\":100,\"purchasable\":true}]";

    @Container
    static final MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");
    private static HttpServer server;
    private static volatile String data;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        registry.add("spring.datasource.url", mysql::getJdbcUrl);
        registry.add("spring.datasource.username", mysql::getUsername);
        registry.add("spring.datasource.password", mysql::getPassword);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/products/briefs", exchange -> {
            try (exchange) {
                String ids = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (!"POST".equals(exchange.getRequestMethod()) || !"[2]".equals(ids)) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                byte[] body = ("{\"code\":\"OK\",\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        registry.add("product-service.base-url", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterAll
    static void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @BeforeEach
    void resetProduct() {
        data = AVAILABLE;
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired CartRepository carts;
    @Autowired CartService service;

    @Test
    void cartWritesRequireLoginAndPositiveQuantities() throws Exception {
        mvc.perform(post(ITEMS).contentType("application/json").content(ADD)).andExpect(status().isUnauthorized());
        mvc.perform(put(ITEMS + "/1").contentType("application/json").content("{\"quantity\":1}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(ITEMS + "/1")).andExpect(status().isUnauthorized());
        mvc.perform(put(ITEMS + "/1").session(session(6L)).contentType("application/json")
                        .content("{\"quantity\":0}")).andExpect(status().isBadRequest());
        mvc.perform(post(SELECT).header("X-Internal-Service-Token", "test-token").contentType("application/json")
                        .content("{\"customerId\":6,\"cartItemIds\":[]}")).andExpect(status().isBadRequest());
    }

    @Test
    void addMergeRefreshUpdateAndDelete() throws Exception {
        MockHttpSession session = session(1L);
        mvc.perform(get(ITEMS)).andExpect(status().isUnauthorized());
        mvc.perform(get(ITEMS).session(session)).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(post(ITEMS).session(session).contentType("application/json").content("{\"productId\":2,\"quantity\":0}"))
                .andExpect(status().isBadRequest());
        String response = mvc.perform(post(ITEMS).session(session).contentType("application/json").content(ADD))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long id = mapper.readTree(response).at("/data/id").asLong();
        mvc.perform(post(ITEMS).session(session).contentType("application/json").content(ADD))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.quantity").value(4));
        data = AVAILABLE.replace("100", "120");
        mvc.perform(get(ITEMS).session(session)).andExpect(jsonPath("$.data[0].price").value(100))
                .andExpect(jsonPath("$.data[0].currentPrice").value(120));
        assertThat(carts.findByCustomerIdAndProductId(1L, 2L).price()).isEqualTo(100L);
        data = "[]";
        mvc.perform(put(ITEMS + "/2").session(session).contentType("application/json").content("{\"quantity\":3}"))
                .andExpect(status().isNoContent());
        assertThat(carts.findByCustomerIdAndProductId(1L, 2L).price()).isEqualTo(100L);
        mvc.perform(get(ITEMS).session(session)).andExpect(jsonPath("$.data[0].purchasable").value(false));
        mvc.perform(post(ITEMS).session(session).contentType("application/json").content(ADD))
                .andExpect(status().isConflict());
        assertThat(carts.findByCustomerIdAndProductId(1L, 2L).quantity()).isEqualTo(3);
        mvc.perform(delete(ITEMS + "/" + id).session(session)).andExpect(status().isNoContent());
        mvc.perform(delete(ITEMS + "/" + id).session(session)).andExpect(status().isNotFound());
        assertThat(carts.findByCustomerId(1L)).isEmpty();
    }

    @Test
    void ownershipAndSelectionNeverTrustCartPrice() throws Exception {
        long id = service.add(3L, 2L, 1).id();
        MockHttpSession other = session(4L);
        mvc.perform(get(ITEMS).session(other)).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(put(ITEMS + "/2").session(other).contentType("application/json").content("{\"quantity\":5}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete(ITEMS + "/" + id).session(other)).andExpect(status().isNotFound());
        String request = "{\"customerId\":3,\"cartItemIds\":[" + id + "]}";
        mvc.perform(post(SELECT).contentType("application/json").content(request)).andExpect(status().isUnauthorized());
        mvc.perform(post(SELECT).header("X-Internal-Service-Token", "test-token").contentType("application/json")
                        .content(request.replace(":3,", ":4,"))).andExpect(status().isNotFound());
        assertThat(carts.findByCustomerIdAndProductId(3L, 2L).quantity()).isEqualTo(1);
        carts.add(3L, 2L, 1, 999L);
        mvc.perform(post(SELECT).header("X-Internal-Service-Token", "test-token").contentType("application/json")
                        .content(request)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].productId").value(2))
                .andExpect(jsonPath("$.data[0].quantity").value(2))
                .andExpect(jsonPath("$.data[0].price").doesNotExist());
    }

    @Test
    void concurrentAddsMergeAndOverflowRollsBack() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> { start.await(); return service.add(5L, 2L, 1); });
            var second = pool.submit(() -> { start.await(); return service.add(5L, 2L, 1); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).id()).isEqualTo(second.get(10, TimeUnit.SECONDS).id());
        } finally {
            pool.shutdownNow();
        }
        assertThatThrownBy(() -> service.add(5L, 2L, Integer.MAX_VALUE)).isInstanceOf(BusinessException.class);
        assertThat(carts.findByCustomerId(5L)).singleElement().satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
    }

    private MockHttpSession session(Long customerId) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(customerId, null,
                AuthorityUtils.createAuthorityList("ROLE_CUSTOMER")));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
        return session;
    }
}
