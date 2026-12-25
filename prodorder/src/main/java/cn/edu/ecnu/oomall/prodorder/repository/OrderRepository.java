package cn.edu.ecnu.oomall.prodorder.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.apache.ibatis.annotations.Param;

import cn.edu.ecnu.oomall.prodorder.domain.Order;
import cn.edu.ecnu.oomall.prodorder.domain.OrderItem;
import cn.edu.ecnu.oomall.prodorder.domain.OrderStatus;

public interface OrderRepository {
    Optional<Order> findByRequest(Long customerId, String requestId);

    Optional<Order> findOwned(Long id, Long customerId, Long shopId);

    List<OrderItem> items(Long orderId);

    void insert(Order order);

    void insertItems(Long orderId, List<OrderItem> items);

    List<Order> list(Filter filter, long offset, int size);

    long count(@Param("filter") Filter filter);

    int change(Long id, OrderStatus previous, OrderStatus next);

    void recordTimeout(String orderSn);

    int cancelIfExpired(String orderSn);

    boolean isPending(String orderSn);

    void recordCancellation(String orderSn);

    void recordRetry(String orderSn);

    List<String> retries();

    void removeRetry(String orderSn);

    record Filter(Long customerId, Long shopId, OrderStatus status, Instant begin, Instant end) { }
}
