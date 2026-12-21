package cn.edu.ecnu.oomall.customer.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.customer.client.ProductBrief;
import cn.edu.ecnu.oomall.customer.client.ProductClient;
import cn.edu.ecnu.oomall.customer.domain.CartItem;
import cn.edu.ecnu.oomall.customer.repository.CartRepository;
import feign.FeignException;

@Service
public class CartService {
    private final CartRepository carts;
    private final ProductClient products;

    public CartService(CartRepository carts, ProductClient products) {
        this.carts = carts;
        this.products = products;
    }

    public List<CartView> list(Long customerId) {
        List<CartItem> items = carts.findByCustomerId(customerId);
        if (items.isEmpty()) {
            return List.of();
        }
        Map<Long, ProductBrief> briefs = loadProducts(items.stream().map(CartItem::productId).toList());
        List<CartView> views = new ArrayList<>();
        for (CartItem item : items) {
            views.add(CartView.of(item, briefs.get(item.productId())));
        }
        return views;
    }

    @Transactional
    public CartView add(Long customerId, Long productId, int quantity) {
        checkQuantity(quantity);
        ProductBrief product = requirePurchasable(productId);
        carts.add(customerId, productId, quantity, product.currentPrice());
        CartItem item = carts.findByCustomerIdAndProductId(customerId, productId);
        checkQuantity(item.quantity());
        return CartView.of(item, product);
    }

    public void update(Long customerId, Long productId, int quantity) {
        checkQuantity(quantity);
        if (carts.updateQuantity(customerId, productId, quantity) == 0) {
            throw notFound();
        }
    }

    public void delete(Long customerId, Long id) {
        if (carts.deleteByIdAndCustomerId(id, customerId) == 0) {
            throw notFound();
        }
    }

    public List<CartSelection> selections(Long customerId, List<Long> ids) {
        List<CartItem> items = carts.findSelected(customerId, ids);
        if (items.size() != ids.size()) {
            throw notFound();
        }
        return items.stream().map(item -> {
            checkQuantity(item.quantity());
            return new CartSelection(item.productId(), (int) item.quantity());
        }).toList();
    }

    private void checkQuantity(long quantity) {
        if (quantity <= 0 || quantity > Integer.MAX_VALUE) {
            throw new BusinessException("FIELD_INVALID", HttpStatus.BAD_REQUEST, "invalid quantity");
        }
    }

    private ProductBrief requirePurchasable(Long productId) {
        ProductBrief product = loadProducts(List.of(productId)).get(productId);
        if (product == null || !product.purchasable()) {
            throw new BusinessException("PRODUCT_UNAVAILABLE", HttpStatus.CONFLICT, "product unavailable");
        }
        return product;
    }

    private Map<Long, ProductBrief> loadProducts(List<Long> ids) {
        ApiResponse<List<ProductBrief>> response;
        try {
            response = products.briefs(ids);
        } catch (FeignException exception) {
            throw productServiceUnavailable();
        }
        if (response == null || !"OK".equals(response.code()) || response.data() == null) {
            throw productServiceUnavailable();
        }
        Map<Long, ProductBrief> briefs = new HashMap<>();
        for (ProductBrief product : response.data()) {
            if (product == null || product.productId() == null || product.currentPrice() == null) {
                throw productServiceUnavailable();
            }
            briefs.put(product.productId(), product);
        }
        return briefs;
    }

    private BusinessException productServiceUnavailable() {
        return new BusinessException("PRODUCT_SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE,
                "product service unavailable");
    }

    private BusinessException notFound() {
        return new BusinessException("CART_ITEM_NOT_FOUND", HttpStatus.NOT_FOUND, "cart item not found");
    }

    public record CartSelection(Long productId, int quantity) { }

    public record CartView(Long id, Long productId, int quantity, Long price, String name,
                           Long currentPrice, boolean purchasable) {
        static CartView of(CartItem item, ProductBrief product) {
            return new CartView(item.id(), item.productId(), (int) item.quantity(), item.price(),
                    product == null ? null : product.name(), product == null ? null : product.currentPrice(),
                    product != null && product.purchasable());
        }
    }
}
