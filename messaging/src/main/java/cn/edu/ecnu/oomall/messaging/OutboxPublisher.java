package cn.edu.ecnu.oomall.messaging;

import java.nio.charset.StandardCharsets;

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
    private final DefaultMQProducer producer;
    private final String topic;
    private final String tag;
    private boolean started;

    public OutboxPublisher(JdbcTemplate jdbc, @Value("${outbox.topic}") String topic,
                           @Value("${rocketmq.name-server}") String address) {
        this.jdbc = jdbc;
        this.topic = topic;
        this.tag = switch (topic) {
            case OrderCanceledV1.TOPIC -> OrderCanceledV1.class.getSimpleName();
            case ProductChangedV1.TOPIC -> ProductChangedV1.class.getSimpleName();
            default -> throw new IllegalArgumentException("unknown topic");
        };
        producer = new DefaultMQProducer(topic + "-publisher");
        producer.setVipChannelEnabled(false);
        producer.setNamesrvAddr(address);
    }

    @Scheduled(fixedDelayString = "${outbox.delay:2000}", initialDelayString = "${rocketmq.initial-delay:0}")
    public void publish() throws MQClientException {
        // 只有订单库的 Outbox 包含定时投递列。普通取消和商品变更仍立即发送。
        String delivery = OrderCanceledV1.TOPIC.equals(topic)
                ? "CEIL(UNIX_TIMESTAMP(deliver_at) * 1000)" : "NULL";
        var pending = jdbc.query("""
                SELECT event_id, payload, %s AS delivery FROM event_publish_record
                WHERE published_at IS NULL AND retry_at <= NOW(6)
                ORDER BY retry_at LIMIT 50
                """.formatted(delivery), (rs, row) -> {
            long deliverAt = rs.getLong("delivery");
            boolean timed = !rs.wasNull();
            String key = rs.getString("event_id");
            byte[] body = rs.getString("payload").getBytes(StandardCharsets.UTF_8);
            if (!timed) {
                return new Message(topic, tag, key, body);
            }
            var message = new Message(OrderTimeoutV1.TOPIC, OrderTimeoutV1.class.getSimpleName(), key, body);
            // 按原支付截止时间投递，积压到期的消息立即检查。
            if (deliverAt > System.currentTimeMillis()) {
                message.setDeliverTimeMs(deliverAt);
            }
            return message;
        });
        if (!pending.isEmpty() && !started) {
            producer.start();
            started = true;
        }
        for (Message message : pending) {
            try {
                if (producer.send(message).getSendStatus() != SendStatus.SEND_OK) {
                    throw new IllegalStateException("broker did not acknowledge event");
                }
                jdbc.update("UPDATE event_publish_record SET published_at = NOW(6) WHERE event_id = ?",
                        message.getKeys());
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception exception) {
                log.warn("Cannot publish event {}", message.getKeys(), exception);
                jdbc.update("UPDATE event_publish_record SET retry_at = NOW(6) + INTERVAL 10 SECOND WHERE event_id = ?",
                        message.getKeys());
                break;
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        producer.shutdown();
    }
}
