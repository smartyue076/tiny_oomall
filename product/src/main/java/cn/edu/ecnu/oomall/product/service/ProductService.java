package cn.edu.ecnu.oomall.product.service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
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
    private final ProductRepository products;
    private final StockOperationRepository stocks;
    private final StringRedisTemplate redis;
    private final ShopClient shopClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public ProductService(ProductRepository products, StockOperationRepository stocks,
                          StringRedisTemplate redis, ShopClient shopClient, ObjectMapper objectMapper) {
        this.products = products;
        this.stocks = stocks;
        this.redis = redis;
        this.shopClient = shopClient;
        this.objectMapper = objectMapper;
    }

    public ProductService(ProductRepository products, StringRedisTemplate redis, ShopClient shopClient) {
        this(products, null, redis, shopClient, new ObjectMapper());
    }

    public Product createProduct(Long merchantId, String name, String description, Long price, Integer stock) {
        ShopSnapshot shop = requireOperatingShop(merchantId);
        Product product = new Product(shop.shopId(), name.trim(), description.trim(), price, stock);
        products.insert(product);
        return product;
    }

    public Page<Product> getOnlineProducts(String name, int page, int pageSize) {
        String normalizedName = normalizeName(name);
        long total = products.countOnlineProducts(normalizedName);
        long offset = (long) page * pageSize;
        List<Product> productsInPage = products.findOnlineProducts(normalizedName, pageSize, offset);
        return new PageImpl<>(productsInPage, PageRequest.of(page, pageSize), total);
    }

    public Product getOnlineProduct(Long productId) {
        Optional<Product> optionalProduct = products.findOnlineById(productId);
        if (optionalProduct.isEmpty()) {
            throw productNotFound();
        }
        return optionalProduct.get();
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
        return product;
    }

    public Page<Product> getReviewQueue(ProductStatus status, String name, int page, int pageSize) {
        String normalizedName = normalizeName(name);
        long total = products.countReviewQueue(status, normalizedName);
        long offset = (long) page * pageSize;
        List<Product> productsInPage = products.findReviewQueue(status, normalizedName, pageSize, offset);
        return new PageImpl<>(productsInPage, PageRequest.of(page, pageSize), total);
    }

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
        return product;
    }

    public Product putOnline(Long merchantId, Long productId) {
        requireOperatingShop(merchantId);
        Product product = ownedProduct(merchantId, productId);
        updateStatus(product, ProductStatus.OFFLINE, ProductStatus.ONLINE);
        return product;
    }

    public Product putOfflineByMerchant(Long merchantId, Long productId) {
        Product product = ownedProduct(merchantId, productId);
        updateStatus(product, ProductStatus.ONLINE, ProductStatus.OFFLINE);
        return product;
    }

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
    }

    @Transactional
    public DeductProductsResponse deductProducts(DeductProductsRequest request) {
        if (stocks.existsByOperationId(request.operationId())) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "operation id already exists");
        }

        validateDistinctProducts(request.items());

        String itemsJson = toItemsJson(request.items());
        StockOperation operation = new StockOperation(
                request.operationId(), request.orderSn(), StockOperationType.DEDUCT, null, itemsJson);
        insertStockOperation(operation);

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

        return new DeductProductsResponse(request.operationId(), request.orderSn(), false);
    }


    @Transactional
    public RestoreProductsResponse restoreProducts(RestoreProductsRequest request) {
        if (stocks.existsByOperationId(request.operationId())) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "operation id already exists");
        }

        Optional<StockOperation> optionalSourceOperation = stocks.findByOperationId(request.sourceOperationId());
        if (optionalSourceOperation.isEmpty()) {
            throw new BusinessException(
                    "STOCK_OPERATION_NOT_FOUND", HttpStatus.NOT_FOUND, "source operation id not found");
        }

        StockOperation sourceOperation = optionalSourceOperation.get();
        if (sourceOperation.getOperationType() != StockOperationType.DEDUCT) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "source operation is not a deduction");
        }

        if (stocks.existsBySourceOperationId(request.sourceOperationId())) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "source operation already restored");
        }

        String itemsJson = sourceOperation.getItems();
        StockOperation operation = new StockOperation(
                request.operationId(), sourceOperation.getOrderSn(), StockOperationType.RESTORE,
                request.sourceOperationId(), itemsJson);
        insertStockOperation(operation);

        Instant updatedAt = Instant.now();
        List<DeductItemRequest> items = parseItemsJson(itemsJson);
        for (DeductItemRequest item : items) {
            int affectedRows = products.restoreStock(item.productId(), item.quantity(), updatedAt);
            if (affectedRows == 0) {
                throw new BusinessException(
                        "PRODUCT_NOT_FOUND", HttpStatus.NOT_FOUND, "product not found");
            }
        }

        return new RestoreProductsResponse(request.operationId(), sourceOperation.getOrderSn(), false);
    }

    private void insertStockOperation(StockOperation operation) {
        try {
            stocks.insert(operation);
        } catch (DuplicateKeyException exception) {
            throw new BusinessException(
                    "STOCK_OPERATION_CONFLICT", HttpStatus.CONFLICT, "stock operation already exists");
        }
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
