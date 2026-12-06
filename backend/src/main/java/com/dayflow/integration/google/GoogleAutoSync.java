package com.dayflow.integration.google;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "dayflow.google.auto-sync.enabled", havingValue = "true")
class GoogleAutoSync {

    private static final Logger log = LoggerFactory.getLogger(GoogleAutoSync.class);
    private static final long MAX_RETRY_SECONDS = 900;
    private final GoogleCredentials credentials;
    private final GoogleWatchStore store;
    private final GoogleCalendarSync sync;
    private final Duration pollInterval;
    private final long retrySeconds;

    GoogleAutoSync(GoogleCredentials credentials, GoogleWatchStore store, GoogleCalendarSync sync,
                   @Value("${dayflow.google.auto-sync.poll-seconds:900}") long pollSeconds,
                   @Value("${dayflow.google.auto-sync.retry-seconds:30}") long retrySeconds) {
        if (pollSeconds < 1 || retrySeconds < 1 || retrySeconds > MAX_RETRY_SECONDS) {
            throw new IllegalArgumentException("Google auto-sync intervals are out of range.");
        }
        this.credentials = credentials;
        this.store = store;
        this.sync = sync;
        this.pollInterval = Duration.ofSeconds(pollSeconds);
        this.retrySeconds = retrySeconds;
    }

    @Scheduled(fixedDelayString = "${dayflow.google.auto-sync.tick-millis:15000}",
            initialDelayString = "${dayflow.google.auto-sync.tick-millis:15000}")
    void run() {
        if (!credentials.configured()) {
            return;
        }
        var now = Instant.now();
        store.prune(now);
        for (var job : store.due(now)) {
            boolean failed = false;
            try {
                var status = sync.syncAutomatically(job.userId());
                failed = status.connected() && (status.lastSyncFailed() || status.failedCount() > 0);
            } catch (RuntimeException exception) {
                failed = true;
            }
            var delay = failed ? Duration.ofSeconds(Math.min(MAX_RETRY_SECONDS,
                    retrySeconds * (1L << Math.min(job.failures(), 10)))) : pollInterval;
            store.finished(job, failed, Instant.now().plus(delay));
            if (failed) {
                log.warn("Google Calendar automatic synchronization will retry in {} seconds.", delay.toSeconds());
            }
        }
    }
}
