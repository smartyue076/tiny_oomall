package cn.edu.ecnu.oomall.prodorder.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;

import cn.edu.ecnu.oomall.messaging.EventConsumer;
import cn.edu.ecnu.oomall.messaging.OrderCanceledV1;
import cn.edu.ecnu.oomall.messaging.OrderTimeoutV1;
import cn.edu.ecnu.oomall.messaging.OutboxPublisher;

class RocketMqFixture {
    static void verifyRecovery(JdbcTemplate jdbc, String orderSn) throws Exception {
        int port;
        int nameserver;
        try (ServerSocket socket = new ServerSocket(0); ServerSocket names = new ServerSocket(0)) {
            port = socket.getLocalPort();
            nameserver = names.getLocalPort();
        }
        // Broker 在路由中公布自身端口，映射到宿主机时需要保持端口一致。
        String command = """
                echo 'brokerIP1=127.0.0.1
                listenPort=%d
                timerWheelEnable=true
                autoCreateTopicEnable=true' > /tmp/broker.conf
                sh mqnamesrv &
                sh mqbroker -n 127.0.0.1:9876 -c /tmp/broker.conf
                """.formatted(port);
        try (var mq = new GenericContainer<>("apache/rocketmq:5.3.1")
                .withEnv("JAVA_OPT_EXT", "-Xms256m -Xmx256m -Xmn128m -XX:MaxDirectMemorySize=256m")
                .withCommand("sh", "-c", command)
                .withExposedPorts(9876, port)
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindPort(nameserver), new ExposedPort(9876)),
                        new PortBinding(Ports.Binding.bindPort(port), new ExposedPort(port))))
                .waitingFor(Wait.forLogMessage(".*The broker.*boot success.*", 1)
                        .withStartupTimeout(Duration.ofMinutes(2)))) {
            String address = "127.0.0.1:" + nameserver;
            OutboxPublisher publisher = new OutboxPublisher(jdbc, OrderCanceledV1.TOPIC, address);
            ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
            AtomicInteger attempts = new AtomicInteger();
            var delivered = new ConcurrentLinkedQueue<String>();
            var consumer = new EventConsumer<>(OrderCanceledV1.TOPIC, "test-restore", OrderCanceledV1.class, mapper) {
                @Override
                public void consume(OrderCanceledV1 event) {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IllegalArgumentException("retry this event");
                    }
                    delivered.add(event.orderSn());
                }
            };
            ReflectionTestUtils.setField(consumer, "address", address);
            var timed = new ConcurrentLinkedQueue<OrderTimeoutV1>();
            var timeoutConsumer = new EventConsumer<>(OrderTimeoutV1.TOPIC, "test-timeout", OrderTimeoutV1.class, mapper) {
                @Override
                public void consume(OrderTimeoutV1 event) {
                    timed.add(event);
                }
            };
            ReflectionTestUtils.setField(timeoutConsumer, "address", address);
            DefaultMQProducer producer = new DefaultMQProducer("test-cancel");
            producer.setNamesrvAddr(address);
            producer.setVipChannelEnabled(false);
            try {
                // Broker 尚未启动，发送失败后取消事件仍应留在 Outbox。
                publisher.publish();
                String pending = "SELECT COUNT(*) FROM event_publish_record WHERE published_at IS NULL";
                assertThat(jdbc.queryForObject(pending, Integer.class)).isEqualTo(2);
                mq.start();
                producer.start();
                byte[] body = mapper.writeValueAsBytes(new OrderCanceledV1("other", 1, Instant.now(), "other"));
                producer.send(new Message(OrderCanceledV1.TOPIC, "Other", body));
                timeoutConsumer.subscribe();
                jdbc.update("UPDATE event_publish_record SET deliver_at = NOW(6) + INTERVAL 15 SECOND, retry_at = NOW(6) WHERE deliver_at IS NOT NULL");
                long deadline = jdbc.queryForObject("SELECT CEIL(UNIX_TIMESTAMP(deliver_at)*1000) FROM event_publish_record WHERE deliver_at IS NOT NULL", Long.class);
                publisher.publish();
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_publish_record WHERE deliver_at IS NOT NULL AND published_at IS NOT NULL", Integer.class)).isOne();
                assertThat(System.currentTimeMillis()).isLessThan(deadline);
                await().atMost(Duration.ofSeconds(60)).until(() -> {
                    publisher.publish();
                    return jdbc.queryForObject(pending, Integer.class) == 0;
                });
                consumer.subscribe();
                await().atMost(Duration.ofSeconds(60)).until(() -> !timed.isEmpty());
                assertThat(System.currentTimeMillis()).isGreaterThanOrEqualTo(deadline);
                assertThat(timed.peek().orderSn()).isEqualTo(orderSn);
                await().atMost(Duration.ofSeconds(90)).until(() -> !delivered.isEmpty());
                assertThat(delivered).containsExactly(orderSn);
                assertThat(attempts.get()).isEqualTo(2);
            } finally {
                timeoutConsumer.shutdown();
                consumer.shutdown();
                publisher.shutdown();
                producer.shutdown();
            }
        }
    }
}
