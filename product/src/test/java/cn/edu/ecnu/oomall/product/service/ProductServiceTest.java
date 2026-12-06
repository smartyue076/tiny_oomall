package cn.edu.ecnu.oomall.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.product.client.ShopClient;
import cn.edu.ecnu.oomall.product.client.ShopSnapshot;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;
import cn.edu.ecnu.oomall.product.domain.StockOperation;
import cn.edu.ecnu.oomall.product.repository.StockOperationRepository;
import cn.edu.ecnu.oomall.product.repository.ProductRepository;
import cn.edu.ecnu.oomall.product.web.DeductItemRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsResponse;

class ProductServiceTest {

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
                products, operations, null, new OnlineShopClient(), new ObjectMapper());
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
    void deductProductsRejectsDuplicateOperationIdWithoutDeductingAgain() {
        InMemoryProductRepository products = new InMemoryProductRepository();
        InMemoryStockOperationRepository operations = new InMemoryStockOperationRepository();
        ProductService service = new ProductService(
                products, operations, null, new OnlineShopClient(), new ObjectMapper());
        Product product = createOnlineProduct(products, 5);
        DeductProductsRequest request = new DeductProductsRequest(
                "deduct-order-002", "order-002", List.of(new DeductItemRequest(product.getId(), 2)));

        service.deductProducts(request);

        assertThatThrownBy(() -> service.deductProducts(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).code())
                        .isEqualTo("STOCK_OPERATION_CONFLICT"));
        assertThat(product.getStock()).isEqualTo(3);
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
        public int insert(StockOperation operation) {
            operations.add(operation);
            return 1;
        }
    }
}
