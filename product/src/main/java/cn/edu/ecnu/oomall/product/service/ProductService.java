package cn.edu.ecnu.oomall.product.service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.api.StockOperationIds;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;
import cn.edu.ecnu.oomall.core.auth.Role;
import cn.edu.ecnu.oomall.core.auth.UserToken;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.product.client.ShopClient;
import cn.edu.ecnu.oomall.product.client.ShopSnapshot;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;
import cn.edu.ecnu.oomall.product.domain.StockOperation;
import cn.edu.ecnu.oomall.product.domain.StockOperationType;
import cn.edu.ecnu.oomall.product.repository.ProductRepository;
import cn.edu.ecnu.oomall.product.repository.StockOperationRepository;
import cn.edu.ecnu.oomall.product.web.DeductItemRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsRequest;
import cn.edu.ecnu.oomall.product.web.DeductProductsResponse;
import cn.edu.ecnu.oomall.product.web.RestoreProductsRequest;
import cn.edu.ecnu.oomall.product.web.RestoreProductsResponse;
import feign.FeignException;

/** 商品创建、审核、查询和上下线用例。 */
@Service
public class ProductService {
    private static final Logger log = LoggerFactory.getLogger(ProductService.class);
    private final ProductRepository products;
    private final StockOperationRepository stocks;
    private final StringRedisTemplate redis;
    private final ShopClient shopClient;
    private final ObjectMapper objectMapper;
    private final Duration detailTtl;
    private final int detailTtlJitterSeconds;

    @Autowired
    public ProductService(ProductRepository products, StockOperationRepository stocks,
                          StringRedisTemplate redis, ShopClient shopClient, ObjectMapper objectMapper,
                          @Value("${product.cache.detail-ttl}") Duration detailTtl,
                          @Value("${product.cache.detail-ttl-jitter-seconds}") int detailTtlJitterSeconds) {
        if (detailTtl.isNegative() || detailTtl.isZero() || detailTtlJitterSeconds < 0) {
            throw new IllegalArgumentException("detail TTL must be positive and jitter must be nonnegative");
        }
        this.products = products;
        this.stocks = stocks;
        this.redis = redis;
        this.shopClient = shopClient;
        this.objectMapper = objectMapper;
        this.detailTtl = detailTtl;
        this.detailTtlJitterSeconds = detailTtlJitterSeconds;
    }

    public ProductService(ProductRepository products, StockOperationRepository stocks,
                          StringRedisTemplate redis, ShopClient shopClient, ObjectMapper objectMapper) {
        this(products, stocks, redis, shopClient, objectMapper, Duration.ofMinutes(10), 60);
    }

    public ProductService(ProductRepository products, StringRedisTemplate redis, ShopClient shopClient) {
        this(products, null, redis, shopClient, new ObjectMapper());
    }

    public List<ProductSnapshot> snapshots(long after, int limit) {
        return products.snapshots(after, limit);
    }

    @Transactional
    public Product createProduct(Long merchantId, String name, String description, Long price, Integer stock) {
        ShopSnapshot shop = requireOperatingShop(merchantId);
        Product product = new Product(shop.shopId(), name.trim(), description.trim(), price, stock);
        products.insert(product);
        products.recordChange(product.getId());
        return product;
    }

    public Page<Product> getOnlineProducts(String name, int page, int pageSize) {
        String normalizedName = normalizeName(name);
        long total = products.countOnlineProducts(normalizedName);
        long offset = (long) page * pageSize;
        List<Product> productsInPage = products.findOnlineProducts(normalizedName, pageSize, offset);
        return new PageImpl<>(productsInPage, PageRequest.of(page, pageSize), total);
    }

    public List<Product> getOnlineProductsByIds(List<Long> ids) {
        return products.findOnlineByIds(ids);
    }

    public Product getOnlineProduct(Long productId) {
        String key = detailCacheKey(productId);
        try {
            String json = redis.opsForValue().get(key);
            if (json != null) {
                Product cached = objectMapper.readValue(json, Product.class);
                if (cached != null && productId.equals(cached.getId()) && cached.getStatus() == ProductStatus.ONLINE) {
                    return cached;
                }
            }
        } catch (DataAccessException | JsonProcessingException exception) {
            log.warn("Cannot read product detail cache for {}", productId, exception);
        }

        Product product = products.findOnlineById(productId).orElseThrow(this::productNotFound);
        try {
            long jitterSeconds = ThreadLocalRandom.current().nextLong(detailTtlJitterSeconds + 1L);
            redis.opsForValue().set(key, objectMapper.writeValueAsString(product), detailTtl.plusSeconds(jitterSeconds));
        } catch (DataAccessException | JsonProcessingException exception) {
            log.warn("Cannot write product detail cache for {}", productId, exception);
        }
        return product;
    }

    public Page<Product> getMerchantProducts(Long merchantId, int page, int pageSize) {
        ShopSnapshot shop = findMerchantShop(merchantId);
        Long shopId = shop.shopId();
        long total = products.countByShopId(shopId);
        long offset = (long) page * pageSize;
        List<Product> productsInPage = products.findByShopId(shopId, pageSize, offset);
        return new PageImpl<>(productsInPage, PageRequest.of(page, pageSize), total);
    }

    public Product getMerchantProduct(Long merchantId, Long productId) {
        return ownedProduct(merchantId, productId);
    }

    @Transactional
    public Product reviseProduct(Long merchantId, Long productId, String name,
                                 String description, Long price, Integer stock) {
        Product product = ownedProduct(merchantId, productId);
        try {
            product.revise(name.trim(), description.trim(), price, stock);
        } catch (IllegalStateException exception) {
            throw invalidStatus();
        }
        product.setUpdatedAt(Instant.now());
        if (products.updateDetail(product) == 0) {
            throw invalidStatus();
        }
        recordChanges(List.of(productId));
        return product;
    }

    public Page<Product> getReviewQueue(ProductStatus status, String name, int page, int pageSize) {
        String normalizedName = normalizeName(name);
        long total = products.countReviewQueue(status, normalizedName);
        long offset = (long) page * pageSize;
        List<Product> productsInPage = products.findReviewQueue(status, normalizedName, pageSize, offset);
        return new PageImpl<>(productsInPage, PageRequest.of(page, pageSize), total);
    }

    @Transactional
    public Product reviewProduct(Long auditorId, Long productId, boolean approved, String reason) {
        Product product = findProduct(productId);
        try {
            if (approved) {
                product.approve(auditorId);
            } else {
                if (reason == null || reason.isBlank()) {
                    throw new BusinessException("FIELD_INVALID", HttpStatus.BAD_REQUEST, "review reason required");
                }
                product.reject(auditorId, reason.trim());
            }
        } catch (IllegalStateException exception) {
            throw invalidStatus();
        }
        product.setUpdatedAt(Instant.now());
        if (products.updateReview(product) == 0) {
            throw invalidStatus();
        }
        recordChanges(List.of(productId));
        return product;
    }

    @Transactional
    public Product putOnline(Long merchantId, Long productId) {
        requireOperatingShop(merchantId);
        Product product = ownedProduct(merchantId, productId);
        updateStatus(product, ProductStatus.OFFLINE, ProductStatus.ONLINE);
        return product;
    }

    @Transactional
    public Product putOfflineByMerchant(Long merchantId, Long productId) {
        Product product = ownedProduct(merchantId, productId);
        updateStatus(product, ProductStatus.ONLINE, ProductStatus.OFFLINE);
        return product;
    }

    @Transactional
    public Product putOfflineByAdmin(Long productId) {
        Product product = findProduct(productId);
        updateStatus(product, ProductStatus.ONLINE, ProductStatus.OFFLINE);
        return product;
    }

    public UserToken authenticate(String sessionId) {
        try {
            ValueOperations<String, String> values = redis.opsForValue();
            String value = values.get("session:" + sessionId);
            if (value == null) {
                throw new IllegalStateException("unauthenticated");
            }
            String[] parts = value.split(":");
            return new UserToken(Long.valueOf(parts[0]), Role.valueOf(parts[1]));
        } catch (IllegalStateException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new BusinessException(
                    "DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "session service unavailable");
        }
    }

    private Product ownedProduct(Long merchantId, Long productId) {
        ShopSnapshot shop = findMerchantShop(merchantId);
        Long shopId = shop.shopId();
        Optional<Product> optionalProduct = products.findByIdAndShopId(productId, shopId);
        if (optionalProduct.isEmpty()) {
            throw new BusinessException("PRODUCT_FORBIDDEN", HttpStatus.FORBIDDEN, "product unavailable");
        }
        return optionalProduct.get();
    }

    private ShopSnapshot requireOperatingShop(Long merchantId) {
        ShopSnapshot shop = findMerchantShop(merchantId);
        if (!"ONLINE".equals(shop.status())) {
            throw new BusinessException("SHOP_NOT_OPERATING", HttpStatus.CONFLICT, "shop is not operating");
        }
        return shop;
    }

    private ShopSnapshot findMerchantShop(Long merchantId) {
        try {
            // 调用 shop 服务的内部接口获取店铺信息，判断商户是否有店铺以及店铺是否处于经营状态
            ApiResponse<ShopSnapshot> response = shopClient.findByMerchantId(merchantId);
            ShopSnapshot shop = response.data();
            if (shop == null || !merchantId.equals(shop.merchantId())) {
                throw new BusinessException("SHOP_FORBIDDEN", HttpStatus.FORBIDDEN, "shop unavailable");
            }
            return shop;
        } catch (BusinessException exception) {
            throw exception;
        } catch (FeignException.NotFound exception) {
            throw new BusinessException("SHOP_NOT_FOUND", HttpStatus.NOT_FOUND, "shop not found");
        } catch (FeignException exception) {
            throw new BusinessException(
                    "DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "shop service unavailable");
        }
    }

    private Product findProduct(Long productId) {
        Optional<Product> optionalProduct = products.findById(productId);
        if (optionalProduct.isEmpty()) {
            throw productNotFound();
        }
        return optionalProduct.get();
    }

    private void updateStatus(Product product, ProductStatus expected, ProductStatus target) {
        try {
            if (target == ProductStatus.ONLINE) {
                product.online();
            } else {
                product.offline();
            }
        } catch (IllegalStateException exception) {
            throw invalidStatus();
        }
        product.setUpdatedAt(Instant.now());
        if (products.updateStatus(product.getId(), expected, target, product.getUpdatedAt()) == 0) {
            throw invalidStatus();
        }
        recordChanges(List.of(product.getId()));
    }

    @Transactional
    public DeductProductsResponse deductProducts(DeductProductsRequest request) {
        validateDistinctProducts(request.items());
        Optional<StockOperation> existing = stocks.findByOperationId(request.operationId());
        if (existing.isPresent()) {
            return replayDeduction(request, existing.get());
        }

        String itemsJson = toItemsJson(request.items());
        StockOperation operation = new StockOperation(
                request.operationId(), request.orderSn(), StockOperationType.DEDUCT, null, itemsJson);
        Optional<StockOperation> concurrent = insertStockOperation(operation);
        if (concurrent.isPresent()) {
            return replayDeduction(request, concurrent.get());
        }

        Instant updatedAt = Instant.now();
        for (DeductItemRequest item : request.items()) {
            int affectedRows = products.deductStock(item.productId(), item.quantity(), updatedAt);
            if (affectedRows == 0) {
                // 因为 BusinessException 继承自 RuntimeException，Spring 会回滚整个 MySQL 事务，所以会同时撤销：
                // - 第 1 步插入的 stock_operation_record
                // - 之前已经成功扣减的商品 A
                // - 其他本事务中的数据库修改
                // 最终不会留下“操作记录存在，但库存没有扣成功”的数据。
                throw new BusinessException(
                        "STOCK_NOT_ENOUGH", HttpStatus.CONFLICT, "stock not enough");
            }
        }

        recordChanges(request.items().stream().map(DeductItemRequest::productId).toList());
        return new DeductProductsResponse(request.operationId(), request.orderSn(), false);
    }


    @Transactional
    public RestoreProductsResponse restoreProducts(RestoreProductsRequest request) {
        Optional<StockOperation> existing = stocks.findByOperationId(request.operationId());
        if (existing.isPresent()) {
            return replayRestore(request, existing.get());
        }

        Optional<StockOperation> optionalSourceOperation = stocks.findByOperationId(request.sourceOperationId())
                .or(() -> findLegacyDeduction(request));
        if (optionalSourceOperation.isEmpty()) {
            throw new BusinessException(
                    "STOCK_OPERATION_NOT_FOUND", HttpStatus.NOT_FOUND, "source operation id not found");
        }

        StockOperation sourceOperation = optionalSourceOperation.get();
        if (sourceOperation.getOperationType() != StockOperationType.DEDUCT) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "source operation is not a deduction");
        }

        String itemsJson = sourceOperation.getItems();
        StockOperation operation = new StockOperation(
                request.operationId(), sourceOperation.getOrderSn(), StockOperationType.RESTORE,
                sourceOperation.getOperationId(), itemsJson);
        Optional<StockOperation> concurrent = insertStockOperation(operation);
        if (concurrent.isPresent()) {
            return replayRestore(request, concurrent.get());
        }

        Instant updatedAt = Instant.now();
        List<DeductItemRequest> items = parseItemsJson(itemsJson);
        for (DeductItemRequest item : items) {
            int affectedRows = products.restoreStock(item.productId(), item.quantity(), updatedAt);
            if (affectedRows == 0) {
                throw new BusinessException(
                        "PRODUCT_NOT_FOUND", HttpStatus.NOT_FOUND, "product not found");
            }
        }

        recordChanges(items.stream().map(DeductItemRequest::productId).toList());
        return new RestoreProductsResponse(request.operationId(), sourceOperation.getOrderSn(), false);
    }

    private void recordChanges(List<Long> ids) {
        ids.forEach(products::recordChange);
        // 事务提交后再失效缓存，避免并发查询把旧库存重新写回 Redis。
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            ids.forEach(this::deleteProductDetailCache);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                ids.forEach(ProductService.this::deleteProductDetailCache);
            }
        });
    }

    private static String detailCacheKey(Long productId) {
        return "product:detail:" + productId;
    }

    private void deleteProductDetailCache(Long productId) {
        try {
            redis.delete(detailCacheKey(productId));
        } catch (DataAccessException exception) {
            log.warn("Cannot evict product detail cache for {}", productId, exception);
        }
    }

    private DeductProductsResponse replayDeduction(DeductProductsRequest request, StockOperation saved) {
        if (saved.getOperationType() != StockOperationType.DEDUCT
                || !request.orderSn().equals(saved.getOrderSn())
                || !request.items().equals(parseItemsJson(saved.getItems()))) {
            throw stockOperationConflict();
        }
        return new DeductProductsResponse(saved.getOperationId(), saved.getOrderSn(), true);
    }

    // 旧订单直接用订单号作为扣减编号。仅对匹配同一订单的归还请求兼容旧记录。
    private Optional<StockOperation> findLegacyDeduction(RestoreProductsRequest request) {
        return StockOperationIds.orderSnFromRestoration(request.operationId())
                .filter(orderSn -> StockOperationIds.deduction(orderSn).equals(request.sourceOperationId()))
                .flatMap(stocks::findByOperationId)
                .filter(source -> source.getOperationId().equals(source.getOrderSn()));
    }

    private RestoreProductsResponse replayRestore(RestoreProductsRequest request, StockOperation saved) {
        boolean legacyReplay = saved.getOrderSn().equals(saved.getSourceOperationId())
                && StockOperationIds.restoration(saved.getOrderSn()).equals(request.operationId())
                && StockOperationIds.deduction(saved.getOrderSn()).equals(request.sourceOperationId());
        if (saved.getOperationType() != StockOperationType.RESTORE
                || (!request.sourceOperationId().equals(saved.getSourceOperationId()) && !legacyReplay)) {
            throw stockOperationConflict();
        }
        return new RestoreProductsResponse(saved.getOperationId(), saved.getOrderSn(), true);
    }

    private Optional<StockOperation> insertStockOperation(StockOperation operation) {
        try {
            stocks.insert(operation);
            return Optional.empty();
        } catch (DuplicateKeyException exception) {
            Optional<StockOperation> existing = stocks.findByOperationIdForShare(operation.getOperationId());
            if (existing.isEmpty()) {
                throw stockOperationConflict();
            }
            return existing;
        }
    }

    private BusinessException stockOperationConflict() {
        return new BusinessException("STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "conflicting stock operation");
    }

    private void validateDistinctProducts(List<DeductItemRequest> items) {
        Set<Long> productIds = new HashSet<>();
        for (DeductItemRequest item : items) {
            if (!productIds.add(item.productId())) {
                throw new BusinessException(
                        "FIELD_INVALID", HttpStatus.BAD_REQUEST, "duplicated product id");
            }
        }
    }

    private String toItemsJson(List<DeductItemRequest> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("cannot serialize stock operation items", exception);
        }
    }

    private List<DeductItemRequest> parseItemsJson(String itemsJson) {
        try {
            return objectMapper.readValue(
                    itemsJson,
                    new TypeReference<List<DeductItemRequest>>() {
                    });
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("cannot parse stock operation items", exception);
        }
    }

    private String normalizeName(String name) {
        if (name == null) {
            return null;
        }
        String trimmedName = name.trim();
        if (trimmedName.isEmpty()) {
            return null;
        }
        return trimmedName;
    }

    private BusinessException productNotFound() {
        return new BusinessException("PRODUCT_NOT_FOUND", HttpStatus.NOT_FOUND, "product not found");
    }

    private BusinessException invalidStatus() {
        return new BusinessException("PRODUCT_STATUS_INVALID", HttpStatus.CONFLICT, "product status invalid");
    }
}
