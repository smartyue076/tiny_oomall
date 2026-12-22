package cn.edu.ecnu.oomall.product.service;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

import cn.edu.ecnu.oomall.messaging.EventConsumer;
import cn.edu.ecnu.oomall.messaging.OrderCanceledV1;
import cn.edu.ecnu.oomall.product.web.RestoreProductsRequest;

@Component
public class OrderCanceledConsumer extends EventConsumer<OrderCanceledV1> {
    private static final String GROUP = "product-restore-v1";
    private final JdbcTemplate jdbc;
    private final ProductService service;
    private final TransactionTemplate transaction;

    public OrderCanceledConsumer(ObjectMapper mapper, JdbcTemplate jdbc, ProductService service,
                                 TransactionTemplate transaction) {
        super(OrderCanceledV1.TOPIC, GROUP, OrderCanceledV1.class, mapper);
        this.jdbc = jdbc;
        this.service = service;
        this.transaction = transaction;
    }

    @Override
    public void consume(OrderCanceledV1 event) {
        if (event.version() != 1 || event.eventId() == null || event.eventId().isBlank()
                || event.occurredAt() == null || event.orderSn() == null || event.orderSn().isBlank()) {
            throw new IllegalArgumentException("invalid cancellation");
        }
        // 监听回调在 MQ 线程内执行，显式开启事务，归还失败时一并回滚消费记录。
        transaction.executeWithoutResult(status -> restore(event));
    }

    private void restore(OrderCanceledV1 event) {
        try {
            jdbc.update("INSERT INTO event_consume_record (event_id, consumer_name) VALUES (?, ?)",
                    event.eventId(), GROUP);
        } catch (DuplicateKeyException duplicate) {
            return;
        }
        service.restoreProducts(new RestoreProductsRequest("restore-" + event.orderSn(), event.orderSn()));
    }
}
