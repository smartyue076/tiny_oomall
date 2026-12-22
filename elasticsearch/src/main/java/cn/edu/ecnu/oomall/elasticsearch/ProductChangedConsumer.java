package cn.edu.ecnu.oomall.elasticsearch;

import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cn.edu.ecnu.oomall.messaging.EventConsumer;
import cn.edu.ecnu.oomall.messaging.ProductChangedV1;

@Component
public class ProductChangedConsumer extends EventConsumer<ProductChangedV1> {
    private final ProductIndex index;

    public ProductChangedConsumer(ObjectMapper mapper, ProductIndex index) {
        super(ProductChangedV1.TOPIC, "search-products-v1", ProductChangedV1.class, mapper);
        this.index = index;
    }

    @Override
    public void consume(ProductChangedV1 event) {
        if (event.version() != 1 || event.eventId() == null || event.eventId().isBlank()
                || event.occurredAt() == null || event.product() == null || event.product().aggregateVersion() < 1) {
            throw new IllegalArgumentException("invalid product event");
        }
        synchronized (index) {
            index.apply(event.product(), event.eventId());
        }
    }
}
