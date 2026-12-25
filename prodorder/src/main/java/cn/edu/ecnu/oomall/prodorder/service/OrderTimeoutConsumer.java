package cn.edu.ecnu.oomall.prodorder.service;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cn.edu.ecnu.oomall.messaging.EventConsumer;
import cn.edu.ecnu.oomall.messaging.OrderTimeoutV1;

@Component
public class OrderTimeoutConsumer extends EventConsumer<OrderTimeoutV1> {
    private final OrderService service;

    public OrderTimeoutConsumer(ObjectMapper mapper, OrderService service) {
        super(OrderTimeoutV1.TOPIC, "prodorder-timeout-v1", OrderTimeoutV1.class, mapper);
        this.service = service;
    }

    @Override
    public void consume(OrderTimeoutV1 event) {
        if (event.version() != 1 || event.occurredAt() == null || event.orderSn() == null
                || event.orderSn().isBlank() || !("timeout-" + event.orderSn()).equals(event.eventId())) {
            throw new IllegalArgumentException("invalid order timeout");
        }
        service.cancelExpired(event.orderSn());
    }
}
