ALTER TABLE stock_operation_record
    ADD COLUMN source_operation_id VARCHAR(64) NULL AFTER operation_type,
    ADD UNIQUE KEY uk_stock_restore_source_operation (source_operation_id);
