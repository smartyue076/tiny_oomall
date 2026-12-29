-- 旧版尚未发送的取消事件交给库存归还重试任务。已发送的消息应在升级前消费完毕。
INSERT INTO order_restore_retry (order_sn)
SELECT JSON_UNQUOTE(JSON_EXTRACT(payload, '$.orderSn'))
FROM event_publish_record
WHERE deliver_at IS NULL AND published_at IS NULL
ON DUPLICATE KEY UPDATE order_sn = order_restore_retry.order_sn;

DELETE FROM event_publish_record WHERE deliver_at IS NULL AND published_at IS NULL;
