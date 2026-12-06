package com.dayflow.integration.google;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class GoogleWatchStore {

    private final JdbcTemplate jdbc;

    GoogleWatchStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    List<Job> due(Instant now) {
        return jdbc.query("""
                SELECT id, user_id, auto_sync_revision, auto_sync_failures
                FROM external_calendar_connections
                WHERE provider = 'GOOGLE' AND encrypted_refresh_token IS NOT NULL
                  AND (auto_sync_due_at IS NULL OR auto_sync_due_at <= ?)
                ORDER BY auto_sync_due_at, id LIMIT 10
                """, (row, index) -> new Job(row.getLong("id"), row.getLong("user_id"),
                row.getLong("auto_sync_revision"), row.getInt("auto_sync_failures")), utc(now));
    }

    void finished(Job job, boolean failed, Instant next) {
        jdbc.update("""
                UPDATE external_calendar_connections
                SET auto_sync_due_at = CASE WHEN auto_sync_revision = ? OR ? THEN ? ELSE auto_sync_due_at END,
                    auto_sync_failures = ?
                WHERE id = ? AND encrypted_refresh_token IS NOT NULL
                """, job.revision(), failed, utc(next), failed ? Math.min(job.failures() + 1, 10) : 0, job.connectionId());
    }

    boolean hasWatch(long calendarId, Instant renewalThreshold) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT COUNT(*) > 0 FROM google_calendar_channels
                WHERE calendar_id = ? AND resource_id IS NOT NULL AND expires_at > ?
                """, Boolean.class, calendarId, utc(renewalThreshold)));
    }

    void reserve(String channelId, long calendarId, byte[] tokenHash, Instant expires) {
        jdbc.update("""
                INSERT INTO google_calendar_channels (channel_id, calendar_id, token_hash, expires_at)
                VALUES (?, ?, ?, ?)
                """, channelId, calendarId, tokenHash, utc(expires));
    }

    void activate(String channelId, String resource, Instant expires) {
        jdbc.update("""
                UPDATE google_calendar_channels SET resource_id = ?, expires_at = ? WHERE channel_id = ?
                """, resource, utc(expires), channelId);
    }

    List<Channel> channels(long connectionId) {
        return jdbc.query("""
                SELECT w.channel_id, w.calendar_id, w.resource_id, c.available
                FROM google_calendar_channels w JOIN external_calendars c ON c.id = w.calendar_id
                WHERE c.connection_id = ?
                """, (row, index) -> new Channel(row.getString("channel_id"), row.getLong("calendar_id"),
                row.getString("resource_id"), row.getBoolean("available")), connectionId);
    }

    void remove(String channelId) {
        jdbc.update("DELETE FROM google_calendar_channels WHERE channel_id = ?", channelId);
    }

    void prune(Instant now) {
        jdbc.update("DELETE FROM google_calendar_channels WHERE expires_at <= ?", utc(now));
    }

    void resetSchedule(long connectionId) {
        jdbc.update("""
                UPDATE external_calendar_connections
                SET auto_sync_due_at = NULL, auto_sync_revision = auto_sync_revision + 1, auto_sync_failures = 0
                WHERE id = ?
                """, connectionId);
    }

    @Transactional
    public boolean notify(String channelId, String resource, byte[] tokenHash, BigDecimal message, boolean initial,
                          Instant now) {
        var matches = jdbc.query("""
                SELECT w.token_hash, w.resource_id, p.id
                FROM google_calendar_channels w JOIN external_calendars c ON c.id = w.calendar_id
                JOIN external_calendar_connections p ON p.id = c.connection_id
                WHERE w.channel_id = ? AND w.expires_at > ? AND c.available = TRUE
                  AND p.provider = 'GOOGLE' AND p.encrypted_refresh_token IS NOT NULL
                """, (row, index) -> new Receipt(row.getBytes("token_hash"), row.getString("resource_id"),
                row.getLong("id")), channelId, utc(now));
        if (matches.isEmpty()) {
            return false;
        }
        var match = matches.getFirst();
        if (!MessageDigest.isEqual(match.tokenHash(), tokenHash)) {
            return false;
        }
        if (match.resource() == null) {
            return initial;
        }
        if (!match.resource().equals(resource)) {
            return false;
        }
        if (!initial && jdbc.update("""
                UPDATE google_calendar_channels SET last_message = ?
                WHERE channel_id = ? AND last_message < ? AND expires_at > ?
                """, message, channelId, message, utc(now)) == 1) {
            jdbc.update("""
                    UPDATE external_calendar_connections
                    SET auto_sync_revision = auto_sync_revision + 1,
                        auto_sync_due_at = CASE WHEN auto_sync_failures > 0 AND auto_sync_due_at > ?
                                               THEN auto_sync_due_at ELSE ? END
                    WHERE id = ? AND encrypted_refresh_token IS NOT NULL
                    """, utc(now), utc(now), match.connectionId());
        }
        return true;
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    record Job(long connectionId, long userId, long revision, int failures) {}

    record Channel(String id, long calendarId, String resource, boolean available) {}

    private record Receipt(byte[] tokenHash, String resource, long connectionId) {}
}
