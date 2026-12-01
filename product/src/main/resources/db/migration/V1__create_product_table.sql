CREATE TABLE goods_product (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    shop_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(1000) NOT NULL,
    price BIGINT NOT NULL,
    stock INT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    reject_reason VARCHAR(500) NULL,
    auditor_id BIGINT NULL,
    audit_time TIMESTAMP NULL,
    gmt_create TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    gmt_modified TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY idx_product_public_list (status, id),
    KEY idx_product_shop_list (shop_id, id)
);
