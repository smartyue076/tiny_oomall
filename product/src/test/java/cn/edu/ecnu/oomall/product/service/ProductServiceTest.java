package cn.edu.ecnu.oomall.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.product.client.ShopClient;
import cn.edu.ecnu.oomall.product.client.ShopSnapshot;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;
import cn.edu.ecnu.oomall.product.domain.StockOperation;
import cn.edu.ecnu.oomall.product.repository.StockOperationRepository;
import cn.edu.ecnu.oomall.product.repository.ProductRepository;
import cn.edu.ecnu.oomall.product.web.DeductItemRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsResponse;
import cn.edu.ecnu.oomall.product.web.RestoreProductsRequest;

class ProductServiceTest {

    @Test
    void onlineDetailUsesCacheWithoutQueryingDatabase() throws Exception {
        ProductRepository products = mock(ProductRepository.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Product product = createOnlineProduct(new InMemoryProductRepository(), 5);
        when(values.get("product:detail:1")).thenReturn(mapper.writeValueAsString(product));
        ProductService service = new ProductService(products, null, redis, new OnlineShopClient(), mapper);

        assertThat(service.getOnlineProduct(1L)).usingRecursiveComparison().isEqualTo(product);
        verifyNoInteractions(products);
    }

    @Test
    void invalidDetailFallsBackAndAttemptsRefillWithConfiguredTtl() throws Exception {
        InMemoryProductRepository products = new InMemoryProductRepository();
        Product product = createOnlineProduct(products, 5);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get("product:detail:1")).thenReturn("broken");
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        Duration ttl = Duration.ofSeconds(90);
        String payload = mapper.writeValueAsString(product);
        doThrow(new RedisConnectionFailureException("unavailable")).when(values).set("product:detail:1", payload, ttl);
        ProductService service = new ProductService(products, null, redis, new OnlineShopClient(), mapper, ttl, 0);

        assertThat(service.getOnlineProduct(1L)).isSameAs(product);
        verify(values).set("product:detail:1", payload, ttl);
    }

    @Test
    void createProductSavesDraftProduct() {
        InMemoryProductRepository products = new InMemoryProductRepository();
        ProductService service = new ProductService(products, null, new OnlineShopClient());

        Product product = service.createProduct(7L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100);

        assertThat(product.getId()).isEqualTo(1L);
        assertThat(product.getShopId()).isEqualTo(10L);
        assertThat(product.getStatus()).isEqualTo(ProductStatus.DRAFT);
        assertThat(products.findById(1L)).containsSame(product);
    }

    @Test
    void createProductRejectsMerchantWhoseShopIsNotOnline() {
        InMemoryProductRepository products = new InMemoryProductRepository();
        ProductService service = new ProductService(products, null, new OfflineShopClient());

        assertThatThrownBy(() -> service.createProduct(
                7L, "Java 编程入门", "Spring Boot 入门教材", 5900L, 100))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("shop is not operating");

        assertThat(products.findById(1L)).isEmpty();
    }

    @Test
    void deductProductsRecordsOperationAndDecreasesStock() {
        InMemoryProductRepository products = new InMemoryProductRepository();
        InMemoryStockOperationRepository operations = new InMemoryStockOperationRepository();
        ProductService service = new ProductService(
                products, operations, mock(StringRedisTemplate.class), new OnlineShopClient(), new ObjectMapper());
        Product product = createOnlineProduct(products, 5);
        DeductProductsRequest request = new DeductProductsRequest(
                "deduct-order-001", "order-001", List.of(new DeductItemRequest(product.getId(), 2)));

        DeductProductsResponse response = service.deductProducts(request);

        assertThat(response.operationId()).isEqualTo("deduct-order-001");
        assertThat(response.alreadyProcessed()).isFalse();
        assertThat(product.getStock()).isEqualTo(3);
        assertThat(operations.existsByOperationId("deduct-order-001")).isTrue();
    }

    @Test
    void deductProductsReplaysOnlyMatchingRequestsWithoutDeductingAgain() {
        InMemoryProductRepository products = new InMemoryProductRepository();
        InMemoryStockOperationRepository operations = new InMemoryStockOperationRepository();
        ProductService service = new ProductService(
                products, operations, mock(StringRedisTemplate.class), new OnlineShopClient(), new ObjectMapper());
        Product product = createOnlineProduct(products, 5);
        DeductProductsRequest request = new DeductProductsRequest(
                "deduct-order-002", "order-002", List.of(new DeductItemRequest(product.getId(), 2)));

        service.deductProducts(request);

        assertThat(service.deductProducts(request).alreadyProcessed()).isTrue();
        DeductProductsRequest changed = new DeductProductsRequest(
                request.operationId(), request.orderSn(), List.of(new DeductItemRequest(product.getId(), 3)));
        assertThatThrownBy(() -> service.deductProducts(changed))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).code())
                        .isEqualTo("STOCK_OPERATION_CONFLICT"));
        assertThat(product.getStock()).isEqualTo(3);
    }

    @Test
    void productChangesEvictOnlyAfterSuccessfulWrites() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ProductService service = new ProductService(new InMemoryProductRepository(), redis, new OnlineShopClient());
        Long id = service.createProduct(7L, "name", "description", 10L, 2).getId();
        verifyNoInteractions(redis);
        service.reviseProduct(7L, id, "new", "description", 20L, 3);
        service.reviewProduct(8L, id, true, null);
        service.putOnline(7L, id);
        service.putOfflineByMerchant(7L, id);
        service.putOnline(7L, id);
        service.putOfflineByAdmin(id);
        assertThatThrownBy(() -> service.putOfflineByAdmin(id)).isInstanceOf(BusinessException.class);
        verify(redis, times(6)).delete("product:detail:" + id);
    }

    @Test
    void stockChangesEvictEachProductAfterCommitEvenIfOneDeleteFails() throws SQLException {
        InMemoryProductRepository products = new InMemoryProductRepository();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ProductService service = new ProductService(products, new InMemoryStockOperationRepository(),
                redis, new OnlineShopClient(), new ObjectMapper());
        Long first = createOnlineProduct(products, 5).getId();
        Long second = createOnlineProduct(products, 5).getId();
        doThrow(new RedisConnectionFailureException("unavailable")).when(redis).delete("product:detail:" + first);
        TransactionTemplate transaction = testTransaction();
        transaction.executeWithoutResult(status -> {
            service.deductProducts(new DeductProductsRequest("deduct", "order",
                    List.of(new DeductItemRequest(first, 1), new DeductItemRequest(second, 1))));
            verifyNoInteractions(redis);
        });
        transaction.executeWithoutResult(status -> {
            service.restoreProducts(new RestoreProductsRequest("restore", "deduct"));
            verify(redis).delete("product:detail:" + first);
            verify(redis).delete("product:detail:" + second);
        });
        verify(redis, times(2)).delete("product:detail:" + first);
        verify(redis, times(2)).delete("product:detail:" + second);
    }

    @Test
    void rolledBackStockChangeDoesNotEvict() throws SQLException {
        InMemoryProductRepository products = new InMemoryProductRepository();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ProductService service = new ProductService(products, new InMemoryStockOperationRepository(),
                redis, new OnlineShopClient(), new ObjectMapper());
        Long id = createOnlineProduct(products, 5).getId();
        testTransaction().executeWithoutResult(status -> {
            service.deductProducts(new DeductProductsRequest("deduct", "order", List.of(new DeductItemRequest(id, 1))));
            status.setRollbackOnly();
        });
        verifyNoInteractions(redis);
    }

    private TransactionTemplate testTransaction() throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(mock(Connection.class));
        return new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    private Product createOnlineProduct(InMemoryProductRepository products, int stock) {
        Product product = new Product(10L, "无线耳机", "库存扣减测试商品", 29900L, stock);
        product.approve(1L);
        product.online();
        products.insert(product);
        return product;
    }

    private static class OnlineShopClient implements ShopClient {
        @Override
        public ApiResponse<ShopSnapshot> findByMerchantId(Long merchantId) {
            return ApiResponse.ok(new ShopSnapshot(10L, merchantId, "ONLINE"));
        }
    }

    private static class OfflineShopClient implements ShopClient {
        @Override
        public ApiResponse<ShopSnapshot> findByMerchantId(Long merchantId) {
            return ApiResponse.ok(new ShopSnapshot(10L, merchantId, "OFFLINE"));
        }
    }

    private static class InMemoryProductRepository implements ProductRepository {
        private final List<Long> changes = new ArrayList<>();

        @Override
        public void recordChange(Long id) {
            changes.add(id);
        }

        @Override
        public List<ProductSnapshot> snapshots(long after, int limit) {
            return savedProducts.stream().filter(p -> p.getId() > after).limit(limit)
                    .map(p -> new ProductSnapshot(p.getId(), p.getShopId(),
                            p.getName(), p.getPrice(), p.getStatus() == ProductStatus.ONLINE && p.getStock() > 0,
                            changes.stream().filter(p.getId()::equals).count())).toList();
        }

        private final List<Product> savedProducts = new ArrayList<>();

        @Override
        public int insert(Product product) {
            product.setId((long) savedProducts.size() + 1);
            savedProducts.add(product);
            return 1;
        }

        @Override
        public Optional<Product> findById(Long id) {
            return savedProducts.stream().filter(product -> product.getId().equals(id)).findFirst();
        }

        @Override
        public Optional<Product> findByIdAndShopId(Long id, Long shopId) {
            return savedProducts.stream()
                    .filter(product -> product.getId().equals(id) && product.getShopId().equals(shopId))
                    .findFirst();
        }

        @Override
        public Optional<Product> findOnlineById(Long id) {
            return savedProducts.stream()
                    .filter(product -> product.getId().equals(id) && product.getStatus() == ProductStatus.ONLINE)
                    .findFirst();
        }

        @Override
        public List<Product> findOnlineByIds(List<Long> ids) {
            return savedProducts.stream()
                    .filter(product -> ids.contains(product.getId()) && product.getStatus() == ProductStatus.ONLINE)
                    .toList();
        }

        @Override
        public List<Product> findOnlineProducts(String name, int limit, long offset) {
            return List.of();
        }

        @Override
        public long countOnlineProducts(String name) {
            return 0;
        }

        @Override
        public List<Product> findByShopId(Long shopId, int limit, long offset) {
            return List.of();
        }

        @Override
        public long countByShopId(Long shopId) {
            return 0;
        }

        @Override
        public List<Product> findReviewQueue(ProductStatus status, String name, int limit, long offset) {
            return List.of();
        }

        @Override
        public long countReviewQueue(ProductStatus status, String name) {
            return 0;
        }

        @Override
        public int updateDetail(Product product) {
            return 1;
        }

        @Override
        public int updateReview(Product product) {
            return 1;
        }

        @Override
        public int updateStatus(Long id, ProductStatus expectedStatus, ProductStatus status, Instant updatedAt) {
            return 1;
        }

        @Override
        public int deductStock(Long productId, Integer quantity, Instant updatedAt) {
            Product product = findById(productId).orElse(null);
            if (product == null || product.getStatus() != ProductStatus.ONLINE
                    || product.getStock() < quantity) {
                return 0;
            }
            product.setStock(product.getStock() - quantity);
            product.setUpdatedAt(updatedAt);
            return 1;
        }

        @Override
        public int restoreStock(Long productId, Integer quantity, Instant updatedAt) {
            Product product = findById(productId).orElse(null);
            if (product == null) {
                return 0;
            }
            product.setStock(product.getStock() + quantity);
            product.setUpdatedAt(updatedAt);
            return 1;
        }
    }

    private static class InMemoryStockOperationRepository implements StockOperationRepository {
        private final List<StockOperation> operations = new ArrayList<>();

        @Override
        public boolean existsByOperationId(String operationId) {
            return operations.stream()
                    .anyMatch(operation -> operation.getOperationId().equals(operationId));
        }

        @Override
        public boolean existsBySourceOperationId(String sourceOperationId) {
            return operations.stream()
                    .anyMatch(operation -> sourceOperationId.equals(operation.getSourceOperationId()));
        }

        @Override
        public Optional<StockOperation> findByOperationId(String operationId) {
            return operations.stream()
                    .filter(operation -> operation.getOperationId().equals(operationId))
                    .findFirst();
        }

        @Override
        public Optional<StockOperation> findByOperationIdForShare(String operationId) {
            return findByOperationId(operationId);
        }

        @Override
        public int insert(StockOperation operation) {
            operations.add(operation);
            return 1;
        }
    }
}
