package cn.edu.ecnu.oomall.messaging;

import java.time.Instant;

public record OrderCanceledV1(String eventId, int version, Instant occurredAt, String orderSn) {
    public static final String TOPIC = "order-canceled-v1";
}
