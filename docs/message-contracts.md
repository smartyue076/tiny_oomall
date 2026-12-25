# Message Contracts

消息统一包含 `eventId`、`version`、`occurredAt` 和业务 ID。禁止直接序列化 JPA Entity。

| Topic | Producer | Consumer | Payload |
| --- | --- | --- | --- |
| `order-timeout-v1` | prodorder | prodorder | `OrderTimeoutV1` |
| `order-canceled-v1` | prodorder | product | `OrderCanceledV1` |
| `product-changed-v1` | product | elasticsearch | `ProductChangedV1` |

下单事务写入 `timeout-{orderSn}`，`deliver_at` 取订单的支付截止时间。发布器立即向 Broker 提交定时消息，积压到期后直接发送。消费组 `prodorder-timeout-v1` 按订单号、待支付状态和数据库时间做条件更新，只有更新成功才在同一事务中写入取消事件。重复投递、已支付和已取消订单不会再次触发库存归还。

消费者校验消息版本，业务失败时抛出异常让 RocketMQ 重试。
