ALTER TABLE event_publish_record
    DROP INDEX idx_pending,
    DROP COLUMN retry_at,
    ADD INDEX idx_pending (published_at, event_id);
