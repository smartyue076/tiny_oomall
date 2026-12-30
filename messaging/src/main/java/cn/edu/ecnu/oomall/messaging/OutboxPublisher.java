package cn.edu.ecnu.oomall.messaging;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.apache.rocketmq.client.exception.MQClientException;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.common.message.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

@Component
@ConditionalOnProperty("outbox.topic")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DefaultMQProducer producer;
    private final String topic;
    private final String tag;
    private boolean started;

    public OutboxPublisher(JdbcTemplate jdbc, ObjectMapper mapper, @Value("${outbox.topic}") String topic,
                           @Value("${rocketmq.name-server}") String address) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.topic = topic;
        this.tag = switch (topic) {
            case OrderTimeoutV1.TOPIC -> OrderTimeoutV1.class.getSimpleName();
            case ProductChangedV1.TOPIC -> ProductChangedV1.class.getSimpleName();
            default -> throw new IllegalArgumentException("unknown topic");
        };
        producer = new DefaultMQProducer(topic + "-publisher");
        producer.setVipChannelEnabled(false);
        producer.setNamesrvAddr(address);
        producer.setRetryTimesWhenSendFailed(2);
    }

    private record Pending(String recordId, Message message) {}

    private List<Pending> pendingTimeouts() {
        return jdbc.query("""
                SELECT order_sn, created_at, CEIL(UNIX_TIMESTAMP(payment_deadline) * 1000) AS delivery
                FROM order_order
                WHERE status = 'PENDING_PAYMENT' AND timeout_published_at IS NULL
                ORDER BY id LIMIT 50
                """, (rs, row) -> {
            String sn = rs.getString("order_sn");
            var event = new OrderTimeoutV1("timeout-" + sn, 1, rs.getTimestamp("created_at").toInstant(), sn);
            Message message;
            try {
                message = new Message(topic, tag, event.eventId(), mapper.writeValueAsBytes(event));
            } catch (JsonProcessingException exception) {
                throw new IllegalStateException("Cannot serialize " + event.eventId(), exception);
            }
            long deliverAt = rs.getLong("delivery");
            if (deliverAt > System.currentTimeMillis()) {
                message.setDeliverTimeMs(deliverAt);
            }
            return new Pending(sn, message);
        });
    }

    private List<Pending> pendingProductChanges() {
        return jdbc.query("""
                SELECT event_id, payload FROM event_publish_record
                WHERE published_at IS NULL
                ORDER BY event_id LIMIT 50
                """, (rs, row) -> {
            String key = rs.getString("event_id");
            byte[] body = rs.getString("payload").getBytes(StandardCharsets.UTF_8);
            return new Pending(key, new Message(topic, tag, key, body));
        });
    }

    @Scheduled(fixedDelayString = "${outbox.delay:2000}", initialDelayString = "${rocketmq.initial-delay:0}")
    public void publish() throws MQClientException {
        boolean orders = OrderTimeoutV1.TOPIC.equals(topic);
        var pending = orders ? pendingTimeouts() : pendingProductChanges();
        if (!pending.isEmpty() && !started) {
            producer.start();
            started = true;
        }
        for (Pending entry : pending) {
            Message message = entry.message();
            try {
                if (producer.send(message).getSendStatus() != SendStatus.SEND_OK) {
                    throw new IllegalStateException("broker did not acknowledge event");
                }
                if (orders) {
                    jdbc.update("""
                            UPDATE order_order SET timeout_published_at = NOW(6), updated_at = updated_at
                            WHERE order_sn = ? AND timeout_published_at IS NULL
                            """, entry.recordId());
                } else {
                    jdbc.update("UPDATE event_publish_record SET published_at = NOW(6) WHERE event_id = ?",
                            entry.recordId());
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                log.warn("Cannot publish event {}", message.getKeys(), exception);
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        producer.shutdown();
    }
}
