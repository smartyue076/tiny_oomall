package cn.edu.ecnu.oomall.messaging;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.common.consumer.ConsumeFromWhere;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;

import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

public abstract class EventConsumer<T> {
    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);
    private final String topic;
    private final String group;
    private final Class<T> type;
    private final ObjectMapper mapper;
    private DefaultMQPushConsumer consumer;

    @Value("${rocketmq.name-server}")
    private String address;

    @Value("${rocketmq.consumer.auto-start:true}")
    private boolean autoStart;

    protected EventConsumer(String topic, String group, Class<T> type, ObjectMapper mapper) {
        this.topic = topic;
        this.group = group;
        this.type = type;
        this.mapper = mapper;
    }

    public abstract void consume(T event);

    @PostConstruct
    void start() throws MQClientException {
        if (autoStart) {
            subscribe();
        }
    }

    public synchronized void subscribe() throws MQClientException {
        if (consumer != null) {
            return;
        }
        DefaultMQPushConsumer client = new DefaultMQPushConsumer(group);
        client.setNamesrvAddr(address);
        client.setConsumeFromWhere(ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        client.setMaxReconsumeTimes(5);
        client.subscribe(topic, type.getSimpleName());
        client.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (var message : messages) {
                try {
                    consume(mapper.readValue(message.getBody(), type));
                } catch (Exception exception) {
                    if (message.getReconsumeTimes() >= client.getMaxReconsumeTimes()) {
                        log.error("Dead letter alert: group={}, key={}", group, message.getKeys(), exception);
                    } else {
                        log.warn("Retry event {}", message.getKeys(), exception);
                    }
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        try {
            client.start();
            consumer = client;
        } catch (MQClientException exception) {
            client.shutdown();
            throw exception;
        }
    }

    @PreDestroy
    public synchronized void shutdown() {
        if (consumer != null) {
            consumer.shutdown();
        }
    }
}
