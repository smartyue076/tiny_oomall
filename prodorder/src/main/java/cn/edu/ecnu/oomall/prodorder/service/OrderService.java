package cn.edu.ecnu.oomall.prodorder.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.prodorder.client.CustomerClient;
import cn.edu.ecnu.oomall.prodorder.client.CustomerClient.Selection;
import cn.edu.ecnu.oomall.prodorder.client.ProductClient;
import cn.edu.ecnu.oomall.prodorder.client.ProductClient.Product;
import cn.edu.ecnu.oomall.prodorder.client.ProductClient.StockItem;
import cn.edu.ecnu.oomall.prodorder.client.ShopClient;
import cn.edu.ecnu.oomall.prodorder.domain.Order;
import cn.edu.ecnu.oomall.prodorder.domain.OrderItem;
import cn.edu.ecnu.oomall.prodorder.domain.OrderStatus;
import cn.edu.ecnu.oomall.prodorder.repository.OrderRepository;
import cn.edu.ecnu.oomall.prodorder.repository.OrderRepository.Filter;
import feign.FeignException;

@Service
public class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private final OrderRepository orders;
    private final CustomerClient customers;
    private final ProductClient products;
    private final ShopClient shops;
    private final TransactionTemplate transaction;
    private final String token;

    public OrderService(OrderRepository orders, CustomerClient customers, ProductClient products,
                        ShopClient shops, TransactionTemplate transaction,
                        @Value("${internal.service-token}") String token) {
        this.orders = orders;
        this.customers = customers;
        this.products = products;
        this.shops = shops;
        this.transaction = transaction;
        this.token = token;
    }

    public Long customer(String session) {
        if (session == null || !session.matches("[a-zA-Z0-9._-]+")) {
            throw new IllegalStateException("unauthenticated");
        }
        Long id = customers.current("JSESSIONID=" + session).data();
        if (id == null) {
            throw new IllegalStateException("unauthenticated");
        }
        return id;
    }

    public void requireShop(String session, Long shopId) {
        if (session == null || session.isBlank()) {
            throw new IllegalStateException("unauthenticated");
        }
        if (!shopId.equals(shops.current(session).data().id())) {
            throw new BusinessException("SHOP_FORBIDDEN", HttpStatus.FORBIDDEN, "shop access denied");
        }
    }

    /**
     * 将顾客勾选的同一店铺的购物车项创建为一笔订单。
     *
     * @param ids 对应 customer_cart.id，由顾客服务校验归属并查出商品 ID 和数量
     * @param requestId 同一顾客重试下单时沿用的请求标识
     */
    public OrderDetail create(Long customerId, List<Long> ids, Long addressId, String message, String requestId) {
        // 先检查幂等记录，避免重试时因购物车或商品价格变化而重复结算。
        String hash = requestHash(ids, addressId, message);
        Order existing = orders.findByRequest(customerId, requestId).orElse(null);
        if (existing != null) {
            return replay(existing, hash);
        }

        // 获取购物车数据
        List<Selection> selected = customers.selections(token, new CustomerClient.SelectionRequest(customerId, ids)).data();
        if (selected.isEmpty() || selected.size() != ids.size()) {
            throw new BusinessException("CART_INVALID", HttpStatus.BAD_REQUEST, "invalid cart selection");
        }
        CustomerClient.Address address = customers.address(customerId, addressId).data();
        // 按商品 ID 关联购物车数量和最新商品快照，两个服务返回的顺序可能不同。
        Map<Long, Product> snapshots = new HashMap<>();
        for (Product product : products.snapshots(token, selected.stream().map(Selection::productId).toList()).data()) {
            snapshots.put(product.productId(), product);
        }
        List<OrderItem> items = new ArrayList<>();
        Long shopId = null;
        // 订单总额以分为单位，按下单时的商品单价 × 购物车数量逐项累加。
        long amount = 0;
        for (Selection selection : selected) {
            Product product = snapshots.get(selection.productId());
            if (product == null) {
                throw new BusinessException("PRODUCT_UNAVAILABLE", HttpStatus.CONFLICT, "product unavailable");
            }
            if (shopId != null && !shopId.equals(product.shopId())) {
                throw new BusinessException("CROSS_SHOP", HttpStatus.BAD_REQUEST, "select products from one shop");
            }
            shopId = product.shopId();
            // 快照只能用于预检，并发下单时以商品服务实际扣减的结果为准。
            if (selection.quantity() > product.stock()) {
                throw new BusinessException("STOCK_NOT_ENOUGH", HttpStatus.CONFLICT, "stock not enough");
            }
            OrderItem item = new OrderItem(product.productId(), product.name(), product.price(), selection.quantity());
            amount = Math.addExact(amount, item.subtotal());
            items.add(item);
        }

        String sn = UUID.randomUUID().toString();
        Order order = new Order(null, sn, customerId, shopId, address.consignee(), address.mobile(), address.address(),
                message, amount, OrderStatus.PENDING_PAYMENT, Instant.now().plus(30, ChronoUnit.MINUTES),
                null, null, null, requestId, hash);
        List<StockItem> stock = items.stream().map(item -> new StockItem(item.productId(), item.quantity())).toList();
        // 本地事务只能回滚订单和订单项。远程扣减成功后若本地写入失败，需要主动归还库存。
        AtomicBoolean deducted = new AtomicBoolean();
        try {
            return transaction.execute(status -> {
                // 先插入订单，利用 (customer_id, request_id) 唯一约束拦住并发重试。
                orders.insert(order);
                // 回查数据库生成的订单 ID，供订单项关联。
                Order saved = orders.findByRequest(customerId, requestId).orElseThrow();
                products.deduct(token, new ProductClient.Deduction(sn, sn, stock));
                deducted.set(true);
                orders.insertItems(saved.id(), items);
                return new OrderDetail(saved, items);
            });
        } catch (FeignException exception) {
            // 批量扣减是原子的，只有超时和服务端异常可能导致结果未知。
            if (exception.status() < 0 || exception.status() >= 500) {
                compensate(sn);
            }
            throw exception;
        } catch (RuntimeException exception) {
            if (deducted.get()) {
                compensate(sn);
            } else if (exception instanceof DuplicateKeyException) {
                Order winner = orders.findByRequest(customerId, requestId).orElseThrow(() -> exception);
                return replay(winner, hash);
            }
            throw exception;
        }
    }

    private String requestHash(List<Long> ids, Long addressId, String message) {
        // 排序后再计算摘要，使勾选顺序不影响幂等判断；用不同前缀区分未留言和空字符串。
        String content = ids.stream().sorted().toList() + ":" + addressId + ":" + (message == null ? "-" : "+" + message);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    private OrderDetail replay(Order order, String hash) {
        if (!order.requestHash().equals(hash)) {
            throw new BusinessException("REQUEST_CONFLICT", HttpStatus.CONFLICT, "request id already used");
        }
        return new OrderDetail(order.atCreation(), orders.items(order.id()));
    }

    private void compensate(String sn) {
        try {
            restore(sn);
        } catch (RuntimeException exception) {
            log.error("Cannot restore stock for order {}", sn, exception);
            orders.recordRetry(sn);
        }
    }

    private void restore(String sn) {
        // 原扣减操作 ID 为订单号。每次重试沿用同一个归还操作 ID，避免重复增加库存。
        products.restore(token, new ProductClient.Restoration("restore-" + sn, sn));
    }

    @Scheduled(fixedDelay = 60000)
    public void retryRestorations() {
        for (String sn : orders.retries()) {
            try {
                restore(sn);
                orders.removeRetry(sn);
            } catch (RuntimeException exception) {
                log.error("Cannot restore stock for order {}", sn, exception);
            }
        }
    }

    public Page<Order> list(Filter filter, int page, int pageSize) {
        if (filter.begin() != null && filter.end() != null && filter.begin().isAfter(filter.end())) {
            throw new BusinessException("FIELD_INVALID", HttpStatus.BAD_REQUEST, "invalid time range");
        }
        PageRequest pageable = PageRequest.of(page, pageSize);
        return new PageImpl<>(orders.list(filter, pageable.getOffset(), pageSize), pageable, orders.count(filter));
    }

    public OrderDetail detail(Long customerId, Long id) {
        return new OrderDetail(owned(id, customerId, null), orders.items(id));
    }

    private Order owned(Long id, Long customerId, Long shopId) {
        return orders.findOwned(id, customerId, shopId).orElseThrow(() ->
                new BusinessException("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND, "order not found"));
    }

    public Order change(Long id, Long customerId, Long shopId, OrderStatus next) {
        Order order = owned(id, customerId, shopId);
        if (!order.status().canChangeTo(next) || !changeStatus(order, next)) {
            if (next == OrderStatus.PAID) {
                Order current = owned(id, customerId, shopId);
                if (current.status() == next) {
                    return current;
                }
            }
            throw new BusinessException("ORDER_STATE_INVALID", HttpStatus.CONFLICT, "order state invalid");
        }
        return owned(id, customerId, shopId);
    }

    private boolean changeStatus(Order order, OrderStatus next) {
        return transaction.execute(status -> {
            // SQL 同时匹配订单 ID 和原状态，付款和取消并发时只有一个更新能成功。
            if (orders.change(order.id(), order.status(), next) == 0) {
                return false;
            }
            if (next == OrderStatus.CANCELED) {
                // 取消状态和待发布事件一起提交，避免订单已取消却没有归还库存的依据。
                orders.recordCancellation(order.orderSn());
            }
            return true;
        });
    }

    @Scheduled(fixedDelay = 60000)
    public void cancelExpired() {
        for (Long id : orders.expired()) {
            Order order = owned(id, null, null);
            if (order.status() == OrderStatus.PENDING_PAYMENT) {
                changeStatus(order, OrderStatus.CANCELED);
            }
        }
    }

    public record OrderDetail(@JsonUnwrapped Order order, List<OrderItem> items) { }
}
