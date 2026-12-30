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
            ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
            OutboxPublisher publisher = new OutboxPublisher(jdbc, mapper, OrderTimeoutV1.TOPIC, address);
            AtomicInteger attempts = new AtomicInteger();
            var firstDelivery = new java.util.concurrent.atomic.AtomicLong();
            var timed = new ConcurrentLinkedQueue<OrderTimeoutV1>();
            var timeoutConsumer = new EventConsumer<>(OrderTimeoutV1.TOPIC, "test-timeout", OrderTimeoutV1.class, mapper) {
                @Override
                public void consume(OrderTimeoutV1 event) {
                    if (attempts.incrementAndGet() == 1) {
                        firstDelivery.set(System.currentTimeMillis());
                        throw new IllegalArgumentException("retry this event");
                    }
                    timed.add(event);
                }
            };
            ReflectionTestUtils.setField(timeoutConsumer, "address", address);
            DefaultMQProducer producer = new DefaultMQProducer("test-timeout-producer");
            producer.setNamesrvAddr(address);
            producer.setVipChannelEnabled(false);
            try {
                // Broker 尚未启动，订单应保持未发布状态。
                publisher.publish();
                String pending = "SELECT COUNT(*) FROM order_order WHERE timeout_published_at IS NULL";
                assertThat(jdbc.queryForObject(pending, Integer.class)).isOne();
                mq.start();
                producer.start();
                byte[] body = mapper.writeValueAsBytes(new OrderTimeoutV1("other", 1, Instant.now(), "other"));
                producer.send(new Message(OrderTimeoutV1.TOPIC, "Other", body));
                timeoutConsumer.subscribe();
                jdbc.update("UPDATE order_order SET payment_deadline = NOW(6) + INTERVAL 15 SECOND WHERE order_sn = ?", orderSn);
                long deadline = jdbc.queryForObject("SELECT CEIL(UNIX_TIMESTAMP(payment_deadline)*1000) FROM order_order WHERE order_sn = ?", Long.class, orderSn);
                publisher.publish();
                assertThat(jdbc.queryForObject(pending, Integer.class)).isZero();
                assertThat(System.currentTimeMillis()).isLessThan(deadline);
                await().atMost(Duration.ofSeconds(60)).until(() -> {
                    publisher.publish();
                    return jdbc.queryForObject(pending, Integer.class) == 0;
                });
                await().atMost(Duration.ofSeconds(60)).until(() -> !timed.isEmpty());
                assertThat(firstDelivery.get()).isGreaterThanOrEqualTo(deadline);
                assertThat(timed.peek().orderSn()).isEqualTo(orderSn);
                assertThat(timed.peek().eventId()).isEqualTo("timeout-" + orderSn);
                assertThat(attempts.get()).isEqualTo(2);
            } finally {
                timeoutConsumer.shutdown();
                publisher.shutdown();
                producer.shutdown();
            }
        }
    }
}
