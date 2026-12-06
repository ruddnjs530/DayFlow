ALTER TABLE external_calendar_connections
    ADD COLUMN auto_sync_due_at DATETIME(6) NULL,
    ADD COLUMN auto_sync_revision BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN auto_sync_failures INT NOT NULL DEFAULT 0;

CREATE TABLE google_calendar_channels (
    channel_id VARCHAR(36) NOT NULL PRIMARY KEY,
    calendar_id BIGINT NOT NULL,
    token_hash VARBINARY(32) NOT NULL,
    resource_id VARCHAR(255) NULL,
    expires_at DATETIME(6) NOT NULL,
    last_message DECIMAL(20,0) NOT NULL DEFAULT 0,
    CONSTRAINT fk_google_channel_calendar FOREIGN KEY (calendar_id)
        REFERENCES external_calendars (id) ON DELETE CASCADE
);
