package com.dayflow.integration.google;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import static java.nio.charset.StandardCharsets.UTF_8;

@Repository
public class GoogleSyncStore {

    private final JdbcTemplate jdbc;
    private final GoogleCredentials credentials;

    GoogleSyncStore(JdbcTemplate jdbc, GoogleCredentials credentials) {
        this.jdbc = jdbc;
        this.credentials = credentials;
    }

    // Take this lock before reading or mutating a user's calendar mappings.
    public void lockLocalWrite(long userId) {
        if (credentials.configured()) {
            lockUser(userId);
        }
    }

    void lockUser(long userId) {
        jdbc.queryForObject("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, userId);
    }

    public void queueSave(long userId, long eventId, boolean localEvent) {
        if (!credentials.configured()) {
            return;
        }
        var connection = connection(userId);
        if (connection == null || !connection.connected()) {
            return;
        }
        int queued = queueExisting(connection.id(), eventId);
        if (queued == 0 && localEvent) {
            jdbc.update("""
                    INSERT INTO external_event_mappings (calendar_id, event_id, external_event_id, sync_status)
                    SELECT id, ?, ?, 'PENDING' FROM external_calendars
                    WHERE connection_id = ? AND remote_id = ? AND primary_calendar = TRUE
                    """, eventId, newExternalId(), connection.id(), bytes(connection.calendarId()));
        }
    }

    public void queueDelete(long userId, long eventId) {
        if (!credentials.configured()) {
            return;
        }
        var connection = connection(userId);
        if (connection != null && connection.connected()) {
            queueExisting(connection.id(), eventId);
        }
    }

    private int queueExisting(long connectionId, long eventId) {
        return jdbc.update("""
                UPDATE external_event_mappings SET sync_status = 'PENDING', revision = revision + 1
                WHERE calendar_id IN (SELECT id FROM external_calendars WHERE connection_id = ?) AND event_id = ?
                """, connectionId, eventId);
    }

    public void requireWritable(long userId, long eventId) {
        var source = eventCalendars(userId, List.of(eventId)).get(eventId);
        if (source != null && !source.writable()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }

    public Map<Long, EventCalendar> eventCalendars(long userId, List<Long> ids) {
        if (!credentials.configured() || ids.isEmpty()) {
            return Map.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        var arguments = new ArrayList<Object>();
        arguments.add(userId);
        arguments.addAll(ids);
        return jdbc.query("""
                SELECT m.event_id, c.id, c.display_name, c.color, c.visible,
                       (p.encrypted_refresh_token IS NULL OR c.available) AS available,
                       (p.encrypted_refresh_token IS NULL OR (c.available AND c.writable)) AS writable
                FROM external_event_mappings m
                JOIN external_calendars c ON c.id = m.calendar_id
                JOIN external_calendar_connections p ON p.id = c.connection_id
                WHERE p.user_id = ? AND m.event_id IN (
                """ + placeholders + ")", result -> {
            var calendars = new HashMap<Long, EventCalendar>();
            while (result.next()) {
                calendars.put(result.getLong("event_id"), new EventCalendar(result.getLong("id"),
                        result.getString("display_name"), result.getString("color"), result.getBoolean("writable"),
                        result.getBoolean("visible") && result.getBoolean("available")));
            }
            return calendars;
        }, arguments.toArray());
    }

    Connection connection(long userId) {
        return first(jdbc.query("""
                SELECT id, calendar_id, encrypted_refresh_token, multi_calendar_authorized, last_synced_at, last_sync_failed
                FROM external_calendar_connections WHERE user_id = ? AND provider = 'GOOGLE'
                """, (row, i) -> new Connection(row.getLong("id"), row.getString("calendar_id"),
                row.getString("encrypted_refresh_token"), row.getBoolean("multi_calendar_authorized"), instant(row, "last_synced_at"),
                row.getBoolean("last_sync_failed")), userId));
    }

    Connection connect(long userId, String calendarId, String encryptedToken) {
        var existing = connection(userId);
        if (existing == null) {
            jdbc.update("""
                    INSERT INTO external_calendar_connections
                    (user_id, provider, calendar_id, encrypted_refresh_token, multi_calendar_authorized)
                    VALUES (?, 'GOOGLE', ?, ?, TRUE)
                    """, userId, calendarId, encryptedToken);
            return connection(userId);
        }
        if (!existing.calendarId().equals(calendarId)) {
            jdbc.update("DELETE FROM external_calendars WHERE connection_id = ?", existing.id());
        } else {
            jdbc.update("UPDATE external_calendars SET sync_token = NULL WHERE connection_id = ?", existing.id());
        }
        jdbc.update("""
                UPDATE external_calendar_connections SET calendar_id = ?, encrypted_refresh_token = ?,
                multi_calendar_authorized = TRUE, last_synced_at = NULL, last_sync_failed = FALSE WHERE id = ?
                """, calendarId, encryptedToken, existing.id());
        return connection(userId);
    }

    void disconnect(long connectionId) {
        jdbc.update("""
                UPDATE external_calendar_connections SET encrypted_refresh_token = NULL, multi_calendar_authorized = FALSE,
                last_synced_at = NULL, last_sync_failed = FALSE WHERE id = ?
                """, connectionId);
        jdbc.update("""
                DELETE FROM external_event_mappings
                WHERE calendar_id IN (SELECT id FROM external_calendars WHERE connection_id = ?) AND event_id IS NULL
                """, connectionId);
        jdbc.update("""
                UPDATE external_event_mappings SET sync_status = 'SYNCED'
                WHERE calendar_id IN (SELECT id FROM external_calendars WHERE connection_id = ?)
                """, connectionId);
        jdbc.update("UPDATE external_calendars SET sync_token = NULL WHERE connection_id = ?", connectionId);
    }

    List<CalendarRow> calendars(long connectionId) {
        return jdbc.query("""
                SELECT id, remote_id, display_name, color, primary_calendar, writable, visible, available, sync_token
                FROM external_calendars WHERE connection_id = ?
                ORDER BY primary_calendar DESC, display_name, id
                """, (row, i) -> new CalendarRow(row.getLong("id"), readId(row, "remote_id"),
                row.getString("display_name"), row.getString("color"), row.getBoolean("primary_calendar"),
                row.getBoolean("writable"), row.getBoolean("visible"), row.getBoolean("available"),
                row.getString("sync_token")), connectionId);
    }

    void updateCalendars(long connectionId, List<GoogleCalendarClient.RemoteCalendar> remote) {
        var existing = new HashMap<String, CalendarRow>();
        calendars(connectionId).forEach(item -> existing.put(item.remoteId(), item));
        for (var calendar : remote) {
            var previous = existing.remove(calendar.id());
            if (previous == null) {
                jdbc.update("""
                        INSERT INTO external_calendars (connection_id, remote_id, display_name, color, primary_calendar, writable)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, connectionId, bytes(calendar.id()), calendar.name(), calendar.color(),
                        calendar.primary(), calendar.writable());
            } else {
                jdbc.update("""
                        UPDATE external_calendars SET display_name = ?, color = ?, primary_calendar = ?,
                        writable = ?, available = TRUE,
                        sync_token = CASE WHEN ? THEN NULL ELSE sync_token END WHERE id = ?
                        """, calendar.name(), calendar.color(), calendar.primary(), calendar.writable(),
                        previous.writable() != calendar.writable(), previous.id());
            }
        }
        existing.values().forEach(item -> jdbc.update("""
                UPDATE external_calendars SET available = FALSE, sync_token = NULL WHERE id = ?
                """, item.id()));
    }

    boolean setVisible(long connectionId, long calendarId, boolean visible) {
        int count = jdbc.update("""
                UPDATE external_calendars SET visible = ? WHERE connection_id = ? AND id = ? AND available = TRUE
                """, visible, connectionId, calendarId);
        return count > 0;
    }

    SyncCounts counts(long connectionId) {
        return jdbc.queryForObject("""
                SELECT COUNT(CASE WHEN sync_status = 'PENDING' THEN 1 END) AS pending,
                       COUNT(CASE WHEN sync_status = 'FAILED' THEN 1 END) AS failed
                FROM external_event_mappings m JOIN external_calendars c ON c.id = m.calendar_id
                WHERE c.connection_id = ?
                """, (row, i) -> new SyncCounts(row.getInt("pending"), row.getInt("failed")), connectionId);
    }

    List<Outgoing> outgoing(long connectionId, boolean includeFailed) {
        return jdbc.query("""
                SELECT m.id, m.external_event_id, m.external_etag, m.revision, e.id AS local_id,
                       c.remote_id, (c.writable AND c.available) AS writable,
                       e.title, e.description, e.start_at, e.end_at, e.all_day
                FROM external_event_mappings m LEFT JOIN calendar_events e ON e.id = m.event_id
                JOIN external_calendars c ON c.id = m.calendar_id
                WHERE c.connection_id = ? AND (m.sync_status = 'PENDING' OR m.sync_status = ?) ORDER BY m.id
                """, (row, i) -> new Outgoing(row.getLong("id"), readId(row, "remote_id"),
                readId(row, "external_event_id"), row.getString("external_etag"), row.getLong("revision"),
                row.getBoolean("writable"), row.getObject("local_id") == null ? null : new GoogleCalendarClient.EventData(
                row.getString("title"), row.getString("description"), row.getObject("start_at", LocalDateTime.class),
                row.getObject("end_at", LocalDateTime.class), row.getBoolean("all_day"))), connectionId,
                includeFailed ? "FAILED" : "PENDING");
    }

    void sent(Outgoing item, String etag) {
        if (item.data() == null) {
            jdbc.update("DELETE FROM external_event_mappings WHERE id = ? AND revision = ?", item.id(), item.revision());
            return;
        }
        // Always keep the server identity, but never acknowledge a newer local edit.
        jdbc.update("""
                UPDATE external_event_mappings
                SET external_etag = ?, last_synced_at = ?,
                    sync_status = CASE WHEN revision = ? THEN 'SYNCED' ELSE sync_status END
                WHERE id = ?
                """, etag, now(), item.revision(), item.id());
    }

    void sendFailed(Outgoing item) {
        jdbc.update("UPDATE external_event_mappings SET sync_status = 'FAILED' WHERE id = ? AND revision = ?",
                item.id(), item.revision());
    }

    void syncFailed(long connectionId, List<Outgoing> items) {
        jdbc.update("UPDATE external_calendar_connections SET last_sync_failed = TRUE WHERE id = ?", connectionId);
        items.forEach(this::sendFailed);
    }

    List<Mapping> mappings(long calendarId) {
        RowMapper<Mapping> mapper = (row, i) -> new Mapping(row.getLong("id"), row.getObject("event_id", Long.class),
                readId(row, "external_event_id"), row.getString("external_etag"), row.getString("sync_status").equals("SYNCED"));
        return jdbc.query("""
                SELECT id, event_id, external_event_id, external_etag, sync_status
                FROM external_event_mappings WHERE calendar_id = ?
                """, mapper, calendarId);
    }

    void insertReceived(long calendarId, long eventId, GoogleCalendarClient.RemoteEvent event) {
        jdbc.update("""
                INSERT INTO external_event_mappings
                (calendar_id, event_id, external_event_id, external_etag, sync_status, last_synced_at)
                VALUES (?, ?, ?, ?, 'SYNCED', ?)
                """, calendarId, eventId, bytes(event.id()), event.etag(), now());
    }

    void updatedFromGoogle(long mappingId, String etag) {
        jdbc.update("UPDATE external_event_mappings SET external_etag = ?, last_synced_at = ? WHERE id = ?",
                etag, now(), mappingId);
    }

    void removeMapping(long mappingId) {
        jdbc.update("DELETE FROM external_event_mappings WHERE id = ?", mappingId);
    }

    void replaceDeletedRemote(long mappingId) {
        jdbc.update("""
                UPDATE external_event_mappings SET external_event_id = ?, external_etag = NULL,
                    sync_status = 'PENDING', revision = revision + 1 WHERE id = ?
                """, newExternalId(), mappingId);
    }

    void clearCursor(long calendarId) {
        jdbc.update("UPDATE external_calendars SET sync_token = NULL WHERE id = ?", calendarId);
    }

    void finishPull(long calendarId, String cursor) {
        jdbc.update("UPDATE external_calendars SET sync_token = ? WHERE id = ?", cursor, calendarId);
    }

    void finishSync(long connectionId, boolean failed) {
        jdbc.update("""
                UPDATE external_calendar_connections
                SET last_synced_at = CASE WHEN ? THEN last_synced_at ELSE ? END, last_sync_failed = ?
                WHERE id = ?
                """, failed, now(), failed, connectionId);
    }

    private static <T> T first(List<T> rows) {
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static byte[] bytes(String id) { return id.getBytes(UTF_8); }

    private static byte[] newExternalId() {
        return bytes(UUID.randomUUID().toString().replace("-", ""));
    }

    private static String readId(ResultSet row, String column) throws SQLException {
        return new String(row.getBytes(column), UTF_8);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }

    record Connection(long id, String calendarId, String encryptedToken, boolean multiCalendarAuthorized, Instant lastSyncedAt,
                      boolean lastSyncFailed) {
        boolean connected() { return encryptedToken != null; }
        @Override public String toString() { return "Google connection " + id; }
    }

    record SyncCounts(int pending, int failed) {}

    record Mapping(long id, Long localId, String externalId, String etag, boolean synced) {}

    record CalendarRow(long id, String remoteId, String name, String color, boolean primary, boolean writable,
                       boolean visible, boolean available, String cursor) {}

    public record EventCalendar(long id, String name, String color, boolean writable, boolean visible) {}

    record Outgoing(long id, String remoteCalendarId, String externalId, String etag, long revision,
                    boolean writable, GoogleCalendarClient.EventData data) {}
}
