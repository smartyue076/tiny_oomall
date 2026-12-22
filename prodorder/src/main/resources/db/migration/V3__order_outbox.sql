CREATE TABLE event_publish_record (
    event_id VARCHAR(100) PRIMARY KEY,
    payload JSON NOT NULL,
    retry_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    published_at TIMESTAMP(6) NULL,
    KEY idx_pending (published_at, retry_at)
);

-- 迁移升级前已经取消、尚未发送的订单。
INSERT INTO event_publish_record (event_id, payload)
SELECT CONCAT('cancel-', order_sn), JSON_OBJECT(
            'eventId', CONCAT('cancel-', order_sn), 'version', 1,
            'occurredAt', DATE_FORMAT(TIMESTAMPADD(SECOND, UNIX_TIMESTAMP(created_at), '1970-01-01'), '%Y-%m-%dT%H:%i:%s.%fZ'), 'orderSn', order_sn)
FROM order_canceled_event;
