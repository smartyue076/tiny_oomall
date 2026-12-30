package cn.edu.ecnu.oomall.prodorder.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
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

import cn.edu.ecnu.oomall.core.api.StockOperationIds;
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
     * @param cartItemIds 购物车项 ID，由顾客服务校验归属
     * @param requestId 同一顾客重试下单时沿用的请求标识
     */
    public OrderDetail create(Long customerId, List<Long> cartItemIds, Long addressId,
                              String message, String requestId) {
        // 重试时沿用首次下单的价格和地址。
        Order existingOrder = orders.findByRequest(customerId, requestId).orElse(null);
        if (existingOrder != null) {
            return replay(existingOrder);
        }

        List<Selection> cartItems = loadCartItems(customerId, cartItemIds);
        CustomerClient.Address shippingAddress = customers.address(customerId, addressId).data();
        Checkout checkout = calculateCheckout(cartItems);
        Order order = buildPendingOrder(customerId, shippingAddress, checkout, message, requestId);
        return saveOrderAndDeductStock(order, checkout.items());
    }

    private List<Selection> loadCartItems(Long customerId, List<Long> cartItemIds) {
        var request = new CustomerClient.SelectionRequest(customerId, cartItemIds);
        List<Selection> cartItems = customers.selections(token, request).data();
        if (cartItems.isEmpty() || cartItems.size() != cartItemIds.size()) {
            throw new BusinessException("CART_INVALID", HttpStatus.BAD_REQUEST, "invalid cart selection");
        }
        return cartItems;
    }

    private record Checkout(Long shopId, List<OrderItem> items, long totalAmount) { }

    private Checkout calculateCheckout(List<Selection> cartItems) {
        List<Long> productIds = cartItems.stream().map(Selection::productId).toList();
        Map<Long, Product> productsById = new HashMap<>();
        for (Product product : products.snapshots(token, productIds).data()) {
            productsById.put(product.productId(), product);
        }

        Long shopId = null;
        long totalAmount = 0;
        List<OrderItem> orderItems = new ArrayList<>();
        for (Selection cartItem : cartItems) {
            Product product = productsById.get(cartItem.productId());
            if (product == null) {
                throw new BusinessException("PRODUCT_UNAVAILABLE", HttpStatus.CONFLICT, "product unavailable");
            }
            if (shopId == null) {
                shopId = product.shopId();
            } else if (!shopId.equals(product.shopId())) {
                throw new BusinessException("CROSS_SHOP", HttpStatus.BAD_REQUEST, "select products from one shop");
            }
            // 快照仅用于预检，并发下单以商品服务实际扣减的结果为准。
            if (cartItem.quantity() > product.stock()) {
                throw new BusinessException("STOCK_NOT_ENOUGH", HttpStatus.CONFLICT, "stock not enough");
            }
            OrderItem orderItem = new OrderItem(product.productId(), product.name(), product.price(), cartItem.quantity());
            totalAmount = Math.addExact(totalAmount, orderItem.subtotal());
            orderItems.add(orderItem);
        }
        return new Checkout(shopId, orderItems, totalAmount);
    }

    private Order buildPendingOrder(Long customerId, CustomerClient.Address shippingAddress, Checkout checkout,
                                    String message, String requestId) {
        String orderSn = UUID.randomUUID().toString();
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant paymentDeadline = createdAt.plus(30, ChronoUnit.MINUTES);
        // 保存收货地址快照，避免顾客修改或删除地址后影响历史订单。
        return new Order(null, orderSn, customerId, checkout.shopId(), shippingAddress.consignee(),
                shippingAddress.mobile(), shippingAddress.address(), message, checkout.totalAmount(),
                OrderStatus.PENDING_PAYMENT, paymentDeadline, null, null, createdAt, requestId);
    }

    private OrderDetail saveOrderAndDeductStock(Order order, List<OrderItem> orderItems) {
        String orderSn = order.orderSn();
        List<StockItem> stockItems = orderItems.stream()
                .map(item -> new StockItem(item.productId(), item.quantity())).toList();
        AtomicBoolean stockDeducted = new AtomicBoolean();
        try {
            return transaction.execute(status -> {
                // 【本地写入失败】订单或明细写入时抛出异常。
                // 【处理】TransactionTemplate 回滚本地写入。此时还未调用商品服务，无需归还库存。
                Order savedOrder = orders.insert(order);
                orders.insertItems(savedOrder.id(), orderItems);

                String deductionId = StockOperationIds.deduction(orderSn);
                // 让 FeignException 传出回调，先回滚本地事务，再由外层判断是否需要归还库存。
                products.deduct(token, new ProductClient.Deduction(deductionId, orderSn, stockItems));
                // 此时商品服务已确认扣减成功。回调返回后，TransactionTemplate 才会提交订单事务。
                stockDeducted.set(true);
                return new OrderDetail(savedOrder, orderItems);
            });
        } catch (FeignException exception) {
            // 【扣减结果未知】请求超时或断连（状态码为负），或收到 5xx。商品服务可能已扣减成功。
            // 【处理】用原扣减编号请求归还库存，再向上抛出原异常。
            if (exception.status() < 0 || exception.status() >= 500) {
                compensate(orderSn);
            }

            // 【扣减被拒绝】4xx（如库存不足返回 409）跳过补偿。
            // 【统一处理】无论是否需要补偿，本次下单均已失败，向上抛出原异常。
            throw exception;
        } catch (RuntimeException exception) {
            if (stockDeducted.get()) {
                // 【扣减成功后本地事务报错】例如执行 COMMIT 时，订单服务与 MySQL 的连接中断。
                // 【处理】本地回滚无法撤销远程扣减，当前实现会请求归还库存，再抛出原异常。
                compensate(orderSn);
            } else if (exception instanceof DuplicateKeyException) {
                // 【唯一键冲突】同一顾客并发提交相同 requestId，另一个请求可能已创建订单。
                // 【处理】按顾客和请求编号回查。查到则重放首次下单结果，查不到则抛出原异常。
                Order concurrentOrder = orders.findByRequest(order.customerId(), order.requestId())
                        .orElseThrow(() -> exception);
                return replay(concurrentOrder);
            }
            throw exception;
        }
    }

    private OrderDetail replay(Order order) {
        return new OrderDetail(order.atCreation(), orders.items(order.id()));
    }

    private void compensate(String orderSn) {
        // 下单事务已结束，先单独记录补偿，再走与取消订单相同的归还流程。
        try {
            orders.recordCompensation(orderSn);
        } catch (RuntimeException exception) {
            // 订单库故障时仍尝试归还库存，避免覆盖原始下单异常。
            log.error("Cannot record stock compensation for order {}", orderSn, exception);
        }
        tryRestoreStock(orderSn);
    }

    @Scheduled(fixedDelayString = "${stock.compensation.delay-ms:10000}")
    public void retryStockCompensation() {
        for (String orderSn : orders.listDueCompensations()) {
            // 领取后即提交，不在远程归还期间持有行锁。
            if (orders.claimCompensation(orderSn) == 1) {
                tryRestoreStock(orderSn);
            }
        }
    }

    private boolean tryRestoreStock(String orderSn) {
        try {
            String restorationId = StockOperationIds.restoration(orderSn);
            String deductionId = StockOperationIds.deduction(orderSn);
            products.restore(token, new ProductClient.Restoration(restorationId, deductionId));
            orders.removeCompensation(orderSn);
            return true;
        } catch (RuntimeException exception) {
            log.error("Stock restoration pending for order {}", orderSn, exception);
            return false;
        }
    }

    private void restoreForCustomer(String sn) {
        if (!tryRestoreStock(sn)) {
            throw new BusinessException("STOCK_RESTORE_PENDING", HttpStatus.SERVICE_UNAVAILABLE,
                    "order canceled, retry cancellation to restore stock");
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
        Order order = owned(id, customerId, null);
        return new OrderDetail(order, orders.items(id),
                order.status() == OrderStatus.CANCELED && orders.hasPendingCompensation(order.orderSn()));
    }

    private Order owned(Long id, Long customerId, Long shopId) {
        return orders.findOwned(id, customerId, shopId).orElseThrow(() ->
                new BusinessException("ORDER_NOT_FOUND", HttpStatus.NOT_FOUND, "order not found"));
    }

    public Order change(Long id, Long customerId, Long shopId, OrderStatus next) {
        Order order = owned(id, customerId, shopId);
        if (next == OrderStatus.CANCELED && order.status() == OrderStatus.CANCELED
                && orders.hasPendingCompensation(order.orderSn())) {
            restoreForCustomer(order.orderSn());
            return order;
        }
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
        Boolean changed = transaction.execute(status -> {
            // SQL 同时匹配订单 ID 和原状态，付款和取消并发时只有一个更新能成功。
            if (orders.change(order.id(), order.status(), next) == 0) {
                return false;
            }
            if (next == OrderStatus.CANCELED) {
                // 先持久化归还任务，避免订单提交后宕机导致漏还。
                orders.recordCompensation(order.orderSn());
            }
            return true;
        });
        if (Boolean.TRUE.equals(changed) && next == OrderStatus.CANCELED) {
            restoreForCustomer(order.orderSn());
        }
        return Boolean.TRUE.equals(changed);
    }

    public void cancelExpired(String orderSn) {
        Boolean canceled = transaction.execute(status -> {
            if (orders.cancelIfExpired(orderSn) == 1) {
                orders.recordCompensation(orderSn);
                return true;
            }
            return false;
        });
        if (Boolean.TRUE.equals(canceled)) {
            tryRestoreStock(orderSn);
        }
    }

    public record OrderDetail(@JsonUnwrapped Order order, List<OrderItem> items, boolean stockRestorePending) {
        public OrderDetail(Order order, List<OrderItem> items) {
            this(order, items, false);
        }
    }
}
