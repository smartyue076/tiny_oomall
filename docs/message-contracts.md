# Message Contracts

消息统一包含 `eventId`、`version`、`occurredAt` 和业务 ID。禁止直接序列化 JPA Entity。

| Topic | Producer | Consumer | Payload |
| --- | --- | --- | --- |
| `order-timeout-v1` | prodorder | prodorder | `OrderTimeoutV1` |
| `product-changed-v1` | product | elasticsearch | `ProductChangedV1` |

订单发布器从 `order_order` 读取仍待支付且 `timeout_published_at` 为空的订单。事件 ID 为 `timeout-{orderSn}`，`occurredAt` 取 `created_at`，定时投递时间取 `payment_deadline`。已到期的消息立即发送。收到 Broker 的 `SEND_OK` 后回写 `timeout_published_at`。商品变更仍使用商品库的 `event_publish_record`。消费组 `prodorder-timeout-v1` 按订单号、待支付状态和数据库时间做条件更新，只有更新成功才在同一事务中记录待归还的订单号。提交后同步调用商品服务，失败后由订单服务定时重试，顾客也可再次提交取消请求。重复投递、已支付和已取消订单不会再次触发库存归还。

消费者校验消息版本，业务失败时抛出异常让 RocketMQ 重试。
