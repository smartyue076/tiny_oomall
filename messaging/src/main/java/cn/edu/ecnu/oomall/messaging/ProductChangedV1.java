package cn.edu.ecnu.oomall.messaging;

import java.time.Instant;

public record ProductChangedV1(String eventId, int version, Instant occurredAt, ProductSnapshot product) {
    public static final String TOPIC = "product-changed-v1";
}
