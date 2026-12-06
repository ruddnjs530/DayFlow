package com.dayflow.integration.google;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.dayflow.calendar.CalendarService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static com.dayflow.integration.google.GoogleCalendarClient.Failure;
import static com.dayflow.integration.google.GoogleSyncStore.CalendarRow;
import static com.dayflow.integration.google.GoogleSyncStore.Connection;
import static com.dayflow.integration.google.GoogleSyncStore.Mapping;
import static com.dayflow.integration.google.GoogleSyncStore.Outgoing;

@Service
public class GoogleCalendarSync {

    private final GoogleCredentials credentials;
    private final GoogleCalendarClient google;
    private final GoogleSyncStore store;
    private final GoogleWatchService watches;
    private final CalendarService calendar;
    private final ObjectProvider<PlatformTransactionManager> transactions;
    private final ReentrantLock[] locks = new ReentrantLock[64];

    GoogleCalendarSync(GoogleCredentials credentials, GoogleCalendarClient google, GoogleSyncStore store,
                       GoogleWatchService watches, CalendarService calendar,
                       ObjectProvider<PlatformTransactionManager> transactions) {
        this.credentials = credentials;
        this.google = google;
        this.store = store;
        this.watches = watches;
        this.calendar = calendar;
        this.transactions = transactions;
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    Status status(long userId) {
        if (!credentials.configured()) {
            return new Status(false, false, null, null, 0, 0, false, false, List.of());
        }
        var connection = store.connection(userId);
        if (connection == null || !connection.connected()) {
            return new Status(true, false, null, null, 0, 0, false, false, List.of());
        }
        var counts = store.counts(connection.id());
        var calendars = store.calendars(connection.id()).stream().filter(CalendarRow::available)
                .map(item -> new CalendarView(item.id(), item.name(), item.color(), item.primary(), item.writable(), item.visible()))
                .toList();
        return new Status(true, true, connection.calendarId(), connection.lastSyncedAt(),
                counts.pending(), counts.failed(), connection.lastSyncFailed(), !connection.multiCalendarAuthorized(), calendars);
    }

    void requireConnectable(long userId) {
        requireConfigured();
        var connection = store.connection(userId);
        if (connection != null && connection.connected() && connection.multiCalendarAuthorized()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }

    Status connect(long userId, String code, String verifier) {
        return locked(userId, () -> {
            requireConnectable(userId);
            var tokens = google.exchange(code, verifier);
            var calendars = google.calendars(tokens.accessToken());
            String calendarId = primaryId(calendars);
            var previous = store.connection(userId);
            if (previous != null && previous.connected() && !previous.calendarId().equals(calendarId)) {
                throw new Failure(403);
            }
            String encryptedToken = credentials.encrypt(tokens.refreshToken(), userId);
            inDatabase(userId, () -> {
                var connection = store.connect(userId, calendarId, encryptedToken);
                store.updateCalendars(connection.id(), calendars);
            });
            pullCalendars(userId, store.connection(userId), tokens.accessToken());
            return status(userId);
        });
    }

    Status sync(long userId) {
        return sync(userId, false);
    }

    Status syncAutomatically(long userId) {
        return sync(userId, true);
    }

    private Status sync(long userId, boolean automatic) {
        requireConfigured();
        return locked(userId, () -> {
            var connection = store.connection(userId);
            if (connection == null || !connection.connected()) {
                if (automatic) {
                    return status(userId);
                }
                throw new ResponseStatusException(HttpStatus.CONFLICT);
            }
            var pending = store.outgoing(connection.id(), true);
            String token = access(userId, connection, pending);
            if (token != null) {
                try {
                    if (connection.multiCalendarAuthorized()) {
                        var calendars = google.calendars(token);
                        if (!primaryId(calendars).equals(connection.calendarId())) {
                            throw new Failure(403);
                        }
                        inDatabase(userId, () -> store.updateCalendars(connection.id(), calendars));
                    }
                    pullCalendars(userId, connection, token);
                    send(userId, token, store.outgoing(connection.id(), true));
                    if (automatic) {
                        watches.maintain(connection, token);
                    }
                } catch (Failure ex) {
                    inDatabase(userId, () -> store.syncFailed(connection.id(), pending));
                }
            }
            return status(userId);
        });
    }

    public void afterLocalChange(long userId) {
        if (!credentials.configured()) {
            return;
        }
        locked(userId, () -> {
            var connection = store.connection(userId);
            if (connection != null && connection.connected()) {
                var pending = store.outgoing(connection.id(), false);
                if (!pending.isEmpty()) {
                    String token = access(userId, connection, pending);
                    if (token != null) {
                        send(userId, token, pending);
                    }
                }
            }
            return null;
        });
    }

    Status setVisible(long userId, long calendarId, boolean visible) {
        requireConfigured();
        inDatabase(userId, () -> {
            var connection = store.connection(userId);
            if (connection == null || !connection.connected() || !store.setVisible(connection.id(), calendarId, visible)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        });
        return status(userId);
    }

    DisconnectResult disconnect(long userId) {
        requireConfigured();
        return locked(userId, () -> {
            var connection = store.connection(userId);
            if (connection == null || !connection.connected()) {
                return new DisconnectResult(false);
            }
            inDatabase(userId, () -> store.disconnect(connection.id()));
            try {
                String refreshToken = credentials.decrypt(connection.encryptedToken(), userId);
                watches.disconnect(connection.id(), refreshToken);
                google.revoke(refreshToken);
                return new DisconnectResult(false);
            } catch (Failure ex) {
                return new DisconnectResult(true);
            }
        });
    }

    private String access(long userId, Connection connection, List<Outgoing> pending) {
        try {
            return google.refresh(credentials.decrypt(connection.encryptedToken(), userId));
        } catch (Failure ex) {
            inDatabase(userId, () -> store.syncFailed(connection.id(), pending));
            return null;
        }
    }

    private void send(long userId, String access, List<Outgoing> pending) {
        for (var item : pending) {
            if (!item.writable()) {
                inDatabase(userId, () -> store.sendFailed(item));
                continue;
            }
            try {
                String etag = null;
                if (item.data() == null) {
                    google.delete(access, item.remoteCalendarId(), item.externalId());
                } else {
                    etag = google.save(access, item.remoteCalendarId(), item.externalId(), item.data(), item.etag() != null);
                }
                String sentEtag = etag;
                inDatabase(userId, () -> store.sent(item, sentEtag));
            } catch (Failure ex) {
                inDatabase(userId, () -> store.sendFailed(item));
            }
        }
    }

    private void pullCalendars(long userId, Connection connection, String access) {
        boolean failed = false;
        for (var item : store.calendars(connection.id())) {
            if (!item.available() || (!connection.multiCalendarAuthorized() && !item.primary())) {
                continue;
            }
            failed |= !pull(userId, item, access);
        }
        boolean syncFailed = failed;
        inDatabase(userId, () -> store.finishSync(connection.id(), syncFailed));
    }

    private boolean pull(long userId, CalendarRow calendarRow, String access) {
        try {
            var cursor = calendarRow.cursor();
            GoogleCalendarClient.Changes changes;
            try {
                changes = google.events(access, calendarRow.remoteId(), cursor);
            } catch (Failure ex) {
                if (ex.status != 410 || cursor == null) {
                    throw ex;
                }
                inDatabase(userId, () -> store.clearCursor(calendarRow.id()));
                cursor = null;
                changes = google.events(access, calendarRow.remoteId(), null);
            }
            var received = changes;
            boolean full = cursor == null;
            inDatabase(userId, () -> applyChanges(userId, calendarRow.id(), received, full));
            return true;
        } catch (Failure ex) {
            return false;
        }
    }

    private void applyChanges(long userId, long calendarId, GoogleCalendarClient.Changes changes, boolean full) {
        var mappings = new HashMap<String, Mapping>();
        store.mappings(calendarId).forEach(mapping -> mappings.put(mapping.externalId(), mapping));
        var seen = new HashSet<String>();
        for (var remote : changes.events()) {
            seen.add(remote.id());
            var mapping = mappings.get(remote.id());
            if (remote.data() == null) {
                if (mapping != null) {
                    applyRemoteDeletion(userId, mapping);
                }
            } else if (mapping == null || (mapping.synced() && !remote.etag().equals(mapping.etag()))) {
                var data = remote.data();
                long localId = calendar.saveFromGoogle(userId, mapping == null ? null : mapping.localId(),
                        data.title(), data.description(), data.startAt(), data.endAt(), data.allDay());
                if (mapping == null) {
                    store.insertReceived(calendarId, localId, remote);
                } else {
                    store.updatedFromGoogle(mapping.id(), remote.etag());
                }
            }
        }
        if (full) {
            mappings.values().stream().filter(mapping -> !seen.contains(mapping.externalId()))
                    .forEach(mapping -> applyRemoteDeletion(userId, mapping));
        }
        store.finishPull(calendarId, changes.nextSyncToken());
    }

    private static String primaryId(List<GoogleCalendarClient.RemoteCalendar> calendars) {
        var primary = calendars.stream().filter(GoogleCalendarClient.RemoteCalendar::primary).toList();
        if (primary.size() != 1 || primary.getFirst().id().length() > 255) {
            throw new Failure(0);
        }
        return primary.getFirst().id();
    }

    private void applyRemoteDeletion(long userId, Mapping mapping) {
        if (mapping.synced()) {
            store.removeMapping(mapping.id());
            if (mapping.localId() != null && mapping.etag() != null) {
                calendar.deleteFromGoogle(userId, mapping.localId());
            }
        } else if (mapping.localId() != null && mapping.etag() != null) {
            // A confirmed remote deletion wins over the old identity, but not over a queued local edit.
            store.replaceDeletedRemote(mapping.id());
        }
    }

    private void requireConfigured() {
        if (!credentials.configured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }

    private void inDatabase(long userId, Runnable work) {
        new TransactionTemplate(transactions.getObject()).executeWithoutResult(status -> {
            store.lockUser(userId);
            work.run();
        });
    }

    private <T> T locked(long userId, Supplier<T> work) {
        var lock = locks[Math.floorMod(userId, locks.length)];
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }

    record Status(boolean configured, boolean connected, String calendarId, Instant lastSyncedAt,
                  int pendingCount, int failedCount, boolean lastSyncFailed, boolean reauthorizationRequired,
                  List<CalendarView> calendars) {}

    record CalendarView(long id, String name, String color, boolean primary, boolean writable, boolean visible) {}

    record DisconnectResult(boolean revocationFailed) {}
}
