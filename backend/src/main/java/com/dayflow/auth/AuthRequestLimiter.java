package com.dayflow.auth;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class AuthRequestLimiter {

    private static final int MAX_WINDOWS = 10_000;

    private final Clock clock;
    private final long windowMillis;
    private final int loginIpLimit;
    private final int loginEmailLimit;
    private final int signupIpLimit;
    private final Map<Key, Window> windows = new HashMap<>();
    private long nextCleanup;

    @Autowired
    AuthRequestLimiter(@Value("${dayflow.auth.window-seconds:60}") int seconds,
                       @Value("${dayflow.auth.login-ip-limit:30}") int loginIpLimit,
                       @Value("${dayflow.auth.login-email-limit:8}") int loginEmailLimit,
                       @Value("${dayflow.auth.signup-ip-limit:20}") int signupIpLimit) {
        this(Clock.systemUTC(), seconds, loginIpLimit, loginEmailLimit, signupIpLimit);
    }

    AuthRequestLimiter(Clock clock, int seconds, int loginIpLimit, int loginEmailLimit, int signupIpLimit) {
        if (seconds < 1 || loginIpLimit < 1 || loginEmailLimit < 1 || signupIpLimit < 1) {
            throw new IllegalArgumentException("Authentication limits must be positive.");
        }
        this.clock = clock;
        this.windowMillis = seconds * 1_000L;
        this.loginIpLimit = loginIpLimit;
        this.loginEmailLimit = loginEmailLimit;
        this.signupIpLimit = signupIpLimit;
    }

    void recordLoginRequest(String address) {
        reserve(new Key(Kind.LOGIN_IP, address), loginIpLimit);
    }

    void recordSignupRequest(String address) {
        reserve(new Key(Kind.SIGNUP_IP, address), signupIpLimit);
    }

    LoginAttempt beginLogin(String email) {
        var key = new Key(Kind.LOGIN_EMAIL, email);
        return new LoginAttempt(key, reserve(key, loginEmailLimit));
    }

    synchronized void succeeded(LoginAttempt attempt) {
        if (windows.get(attempt.key()) == attempt.window() && --attempt.window().attempts == 0) {
            windows.remove(attempt.key());
        }
    }

    private synchronized Window reserve(Key key, int limit) {
        long now = clock.millis();
        if (now >= nextCleanup) {
            windows.values().removeIf(window -> window.expiresAt <= now);
            nextCleanup = now + windowMillis;
        }
        Window current = windows.get(key);
        if (current == null || current.expiresAt <= now) {
            if (current == null && windows.size() >= MAX_WINDOWS) {
                throw new LimitExceeded(windowMillis);
            }
            current = new Window(now + windowMillis);
            windows.put(key, current);
        }
        if (current.attempts >= limit) {
            throw new LimitExceeded(current.expiresAt - now);
        }
        current.attempts++;
        return current;
    }

    private enum Kind { LOGIN_IP, LOGIN_EMAIL, SIGNUP_IP }

    private record Key(Kind kind, String value) {}

    record LoginAttempt(Key key, Window window) {}

    private static final class Window {
        private final long expiresAt;
        private int attempts;

        private Window(long expiresAt) {
            this.expiresAt = expiresAt;
        }
    }

    static final class LimitExceeded extends ResponseStatusException {
        private final HttpHeaders headers = new HttpHeaders();

        LimitExceeded(long remainingMillis) {
            super(HttpStatus.TOO_MANY_REQUESTS);
            headers.set(HttpHeaders.RETRY_AFTER, Long.toString((remainingMillis + 999) / 1_000));
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }
    }
}
