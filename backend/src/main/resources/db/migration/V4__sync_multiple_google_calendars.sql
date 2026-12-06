ALTER TABLE external_calendar_connections ADD COLUMN multi_calendar_authorized BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE external_calendars (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    connection_id BIGINT NOT NULL,
    remote_id VARBINARY(1024) NOT NULL,
    display_name VARCHAR(255) NOT NULL,
    color VARCHAR(7) NOT NULL,
    primary_calendar BOOLEAN NOT NULL,
    writable BOOLEAN NOT NULL,
    visible BOOLEAN NOT NULL DEFAULT TRUE,
    available BOOLEAN NOT NULL DEFAULT TRUE,
    sync_token TEXT NULL,
    CONSTRAINT fk_external_calendar_connection FOREIGN KEY (connection_id) REFERENCES external_calendar_connections (id),
    CONSTRAINT uk_external_calendar_remote UNIQUE (connection_id, remote_id)
);

INSERT INTO external_calendars
    (connection_id, remote_id, display_name, color, primary_calendar, writable, sync_token)
SELECT id, calendar_id, calendar_id, '#3b82f6', TRUE, TRUE, sync_token
FROM external_calendar_connections;

ALTER TABLE external_event_mappings RENAME TO external_event_mappings_v3;

CREATE TABLE external_event_mappings (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    event_id BIGINT NULL,
    calendar_id BIGINT NOT NULL,
    external_event_id VARBINARY(1024) NOT NULL,
    external_etag VARCHAR(255) NULL,
    sync_status VARCHAR(10) NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    last_synced_at DATETIME(6) NULL,
    CONSTRAINT fk_calendar_mapping_event FOREIGN KEY (event_id) REFERENCES calendar_events (id) ON DELETE SET NULL,
    CONSTRAINT fk_calendar_mapping_calendar FOREIGN KEY (calendar_id) REFERENCES external_calendars (id) ON DELETE CASCADE,
    CONSTRAINT uk_calendar_mapping_local_event UNIQUE (event_id),
    CONSTRAINT uk_calendar_mapping_remote_event UNIQUE (calendar_id, external_event_id)
);

INSERT INTO external_event_mappings
    (id, event_id, calendar_id, external_event_id, external_etag, sync_status, revision, last_synced_at)
SELECT m.id, m.event_id, c.id, m.external_event_id, m.external_etag, m.sync_status, m.revision, m.last_synced_at
FROM external_event_mappings_v3 m JOIN external_calendars c ON c.connection_id = m.connection_id;

DROP TABLE external_event_mappings_v3;
ALTER TABLE external_calendar_connections DROP COLUMN sync_token;
