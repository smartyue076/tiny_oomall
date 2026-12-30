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

    default Order insert(Order order) {
        GeneratedKey key = new GeneratedKey();
        insertOrder(order, key);
        return order.withId(key.id);
    }

    void insertOrder(@Param("order") Order order, @Param("key") GeneratedKey key);

    // Order 是不可变记录，单独接收 MyBatis 回填的自增主键。
    final class GeneratedKey {
        private Long id;

        public void setId(Long id) {
            this.id = id;
        }
    }

    void insertItems(Long orderId, List<OrderItem> items);

    List<Order> list(Filter filter, long offset, int size);

    long count(@Param("filter") Filter filter);

    int change(Long id, OrderStatus previous, OrderStatus next);

    int cancelIfExpired(String orderSn);

    void recordCompensation(String orderSn);

    List<String> listDueCompensations();

    int claimCompensation(String orderSn);

    boolean hasPendingCompensation(String orderSn);

    void removeCompensation(String orderSn);

    record Filter(Long customerId, Long shopId, OrderStatus status, Instant begin, Instant end) { }
}
