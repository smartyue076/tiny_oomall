package cn.edu.ecnu.oomall.prodorder.domain;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonIgnore;

public record Order(Long id, String orderSn, Long customerId, Long shopId, String consignee,
                    String mobile, String address, String message, long productAmount, OrderStatus status,
                    Instant paymentDeadline, Instant shippedAt, Instant completedAt, Instant createdAt,
                    @JsonIgnore String requestId) {
    public Order withId(long generatedId) {
        return new Order(generatedId, orderSn, customerId, shopId, consignee, mobile, address, message,
                productAmount, status, paymentDeadline, shippedAt, completedAt, createdAt, requestId);
    }

    /** 重放创建请求时返回首次响应，后续状态由详情接口查询。 */
    public Order atCreation() {
        return new Order(id, orderSn, customerId, shopId, consignee, mobile, address, message, productAmount,
                OrderStatus.PENDING_PAYMENT, paymentDeadline, null, null, createdAt, requestId);
    }
}
