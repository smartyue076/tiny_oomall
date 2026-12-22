CREATE TABLE event_publish_record (
    event_id VARCHAR(100) PRIMARY KEY,
    payload JSON NOT NULL,
    retry_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    published_at TIMESTAMP(6) NULL,
    KEY idx_pending (published_at, retry_at)
);

ALTER TABLE goods_product ADD COLUMN aggregate_version BIGINT NOT NULL DEFAULT 1;

CREATE TABLE event_consume_record (
    event_id VARCHAR(100) NOT NULL,
    consumer_name VARCHAR(64) NOT NULL,
    consumed_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (event_id, consumer_name)
);
