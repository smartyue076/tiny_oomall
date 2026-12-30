CREATE TABLE order_order (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_sn VARCHAR(64) NOT NULL UNIQUE,
    customer_id BIGINT NOT NULL,
    shop_id BIGINT NOT NULL,
    consignee VARCHAR(128) NOT NULL,
    mobile VARCHAR(32) NOT NULL,
    address VARCHAR(500) NOT NULL,
    message VARCHAR(500),
    product_amount BIGINT NOT NULL,
    status VARCHAR(32) NOT NULL,
    payment_deadline TIMESTAMP(6) NOT NULL,
    timeout_published_at TIMESTAMP(6) NULL,
    shipped_at TIMESTAMP(6) NULL,
    completed_at TIMESTAMP(6) NULL,
    request_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_customer_request (customer_id, request_id),
    KEY idx_customer_created (customer_id, created_at),
    KEY idx_shop_created (shop_id, created_at),
    KEY idx_expired (status, payment_deadline),
    KEY idx_timeout_publish (status, timeout_published_at, id)
) DEFAULT CHARSET=utf8mb4;

CREATE TABLE order_item (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    product_name VARCHAR(128) NOT NULL,
    price BIGINT NOT NULL,
    quantity INT NOT NULL,
    gmt_create TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    UNIQUE KEY uk_order_product (order_id, product_id),
    FOREIGN KEY (order_id) REFERENCES order_order(id)
);

CREATE TABLE stock_compensation_record (
    order_sn VARCHAR(64) PRIMARY KEY,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    retry_count INT NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP(6) NOT NULL DEFAULT (CURRENT_TIMESTAMP(6) + INTERVAL 10 SECOND),
    KEY idx_compensation_due (next_retry_at, order_sn)
);
