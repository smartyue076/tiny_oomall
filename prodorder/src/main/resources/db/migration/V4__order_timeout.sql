ALTER TABLE event_publish_record ADD COLUMN deliver_at TIMESTAMP(6) NULL;

-- 升级时只补录一次，之后由下单事务写入。
INSERT INTO event_publish_record (event_id, payload, deliver_at)
SELECT CONCAT('timeout-', order_sn), JSON_OBJECT(
    'eventId', CONCAT('timeout-', order_sn), 'version', 1,
    'occurredAt', DATE_FORMAT(UTC_TIMESTAMP(6), '%Y-%m-%dT%H:%i:%s.%fZ'),
    'orderSn', order_sn), payment_deadline
FROM order_order WHERE status = 'PENDING_PAYMENT';
