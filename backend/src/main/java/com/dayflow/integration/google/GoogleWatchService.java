package com.dayflow.integration.google;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class GoogleWatchService {

    static final String WEBHOOK_PATH = "/api/integrations/google/webhook";
    private static final Logger log = LoggerFactory.getLogger(GoogleWatchService.class);
    private static final Duration RENEW_BEFORE = Duration.ofHours(1);
    private final GoogleCalendarClient google;
    private final GoogleSyncStore calendars;
    private final GoogleWatchStore watches;
    private final boolean enabled;
    private final URI address;

    GoogleWatchService(GoogleCalendarClient google, GoogleSyncStore calendars, GoogleWatchStore watches,
                       @Value("${dayflow.google.auto-sync.enabled:false}") boolean enabled,
                       @Value("${dayflow.google.auto-sync.webhook-url:}") String url) {
        this.google = google;
        this.calendars = calendars;
        this.watches = watches;
        this.enabled = enabled;
        this.address = enabled && !url.isBlank() ? callbackAddress(url) : null;
    }

    private static URI callbackAddress(String value) {
        try {
            URI uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getUserInfo() == null && WEBHOOK_PATH.equals(uri.getPath())
                    && uri.getRawQuery() == null && uri.getRawFragment() == null) {
                return uri;
            }
        } catch (IllegalArgumentException ignored) {
            // Keep polling active if the optional webhook address is unusable.
        }
        log.warn("Google Calendar webhook address is invalid; automatic polling remains available.");
        return null;
    }

    boolean incomingEnabled() {
        return address != null;
    }

    boolean receive(String channel, String resource, String token, String number, String state) {
        if (channel == null || !channel.matches("[0-9a-f-]{36}") || resource == null || resource.isBlank()
                || resource.length() > 255 || token == null || !token.matches("[A-Za-z0-9_-]{43}")
                || number == null || !number.matches("[1-9][0-9]{0,19}")) {
            return false;
        }
        boolean initial = "sync".equals(state);
        if (!initial && !"exists".equals(state) && !"not_exists".equals(state)) {
            return false;
        }
        return watches.notify(channel, resource, hash(token), new BigDecimal(number), initial, Instant.now());
    }

    void maintain(GoogleSyncStore.Connection connection, String access) {
        if (address == null) {
            return;
        }
        long connectionId = connection.id();
        var current = watches.channels(connectionId);
        current.stream().filter(channel -> !channel.available()).forEach(channel -> close(access, channel));
        var now = Instant.now();
        for (var calendar : calendars.calendars(connectionId)) {
            if (calendar.available() && (connection.multiCalendarAuthorized() || calendar.primary())
                    && !watches.hasWatch(calendar.id(), now.plus(RENEW_BEFORE))) {
                var channel = open(calendar, access, now);
                if (channel != null) {
                    current.stream().filter(old -> old.calendarId() == calendar.id() && old.resource() != null)
                            .forEach(old -> close(access, old));
                }
            }
        }
    }

    private String open(GoogleSyncStore.CalendarRow calendar, String access, Instant now) {
        String id = UUID.randomUUID().toString();
        byte[] random = new byte[32];
        GoogleCredentials.RANDOM.nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        watches.reserve(id, calendar.id(), hash(token), now.plus(Duration.ofMinutes(2)));
        try {
            var channel = google.watch(access, calendar.remoteId(), address, id, token);
            watches.activate(id, channel.resource(), channel.expiresAt());
            return id;
        } catch (GoogleCalendarClient.Failure failure) {
            watches.remove(id);
            log.warn("Google Calendar watch request failed (status {}).", failure.status);
            return null;
        }
    }

    void disconnect(long connectionId, String refreshToken) {
        if (!enabled) {
            return;
        }
        var channels = watches.channels(connectionId);
        watches.resetSchedule(connectionId);
        if (channels.isEmpty()) {
            return;
        }
        String access;
        try {
            access = google.refresh(refreshToken);
        } catch (GoogleCalendarClient.Failure failure) {
            channels.forEach(channel -> watches.remove(channel.id()));
            log.warn("Unable to refresh Google Calendar credentials for watch cleanup.");
            return;
        }
        channels.forEach(channel -> close(access, channel));
    }

    private void close(String access, GoogleWatchStore.Channel channel) {
        watches.remove(channel.id());
        if (channel.resource() != null) {
            try {
                google.stopWatch(access, channel.id(), channel.resource());
            } catch (GoogleCalendarClient.Failure failure) {
                log.warn("Google Calendar watch cleanup failed (status {}).", failure.status);
            }
        }
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable.", ex);
        }
    }
}
