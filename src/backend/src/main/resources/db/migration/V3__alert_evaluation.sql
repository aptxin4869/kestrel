CREATE INDEX processed_error_events_project_processed_idx
    ON processed_error_events (project_id, processed_at DESC);

CREATE INDEX notification_deliveries_pending_idx
    ON notification_deliveries (last_attempt_at, attempts) WHERE status = 'PENDING';
