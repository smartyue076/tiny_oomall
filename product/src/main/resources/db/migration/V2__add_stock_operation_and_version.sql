CREATE TABLE stock_operation_record (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    operation_id VARCHAR(64) NOT NULL,
    order_sn VARCHAR(64) NOT NULL,
    operation_type ENUM('DEDUCT', 'RESTORE') NOT NULL,
    items JSON NOT NULL,
    gmt_create TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_stock_operation_id (operation_id)
);
