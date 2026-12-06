CREATE TABLE external_calendar_connections (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    provider VARCHAR(20) NOT NULL,
    calendar_id VARCHAR(255) NOT NULL,
    encrypted_refresh_token TEXT NULL,
    sync_token TEXT NULL,
    last_synced_at DATETIME(6) NULL,
    last_sync_failed BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT fk_external_connection_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uk_external_connection_provider UNIQUE (user_id, provider)
);

CREATE TABLE external_event_mappings (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NULL,
    connection_id BIGINT NOT NULL,
    external_event_id VARBINARY(1024) NOT NULL,
    external_etag VARCHAR(255) NULL,
    sync_status VARCHAR(10) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    last_synced_at DATETIME(6) NULL,
    CONSTRAINT fk_external_mapping_event FOREIGN KEY (event_id) REFERENCES calendar_events (id) ON DELETE SET NULL,
    CONSTRAINT fk_external_mapping_connection FOREIGN KEY (connection_id) REFERENCES external_calendar_connections (id),
    CONSTRAINT uk_external_mapping_event UNIQUE (connection_id, event_id),
    CONSTRAINT uk_external_mapping_google UNIQUE (connection_id, external_event_id)
);
