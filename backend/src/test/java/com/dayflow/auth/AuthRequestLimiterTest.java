package com.dayflow.auth;

import java.time.Clock;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthRequestLimiterTest {

    @Test
    void separatesLoginAndSignupAndReturnsTheRemainingWindow() {
        var clock = mock(Clock.class);
        when(clock.millis()).thenReturn(10_000L);
        var limiter = new AuthRequestLimiter(clock, 5, 2, 2, 1);
        limiter.recordSignupRequest("127.0.0.1");
        limiter.recordLoginRequest("127.0.0.1");
        limiter.recordLoginRequest("127.0.0.1");

        when(clock.millis()).thenReturn(13_750L);
        assertThatThrownBy(() -> limiter.recordLoginRequest("127.0.0.1"))
                .isInstanceOfSatisfying(AuthRequestLimiter.LimitExceeded.class, error ->
                        assertThat(error.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("2"));
        assertThatThrownBy(() -> limiter.recordSignupRequest("127.0.0.1"))
                .isInstanceOf(AuthRequestLimiter.LimitExceeded.class);
        limiter.recordSignupRequest("127.0.0.2");

        when(clock.millis()).thenReturn(15_000L);
        limiter.recordLoginRequest("127.0.0.1");
        limiter.recordSignupRequest("127.0.0.1");
    }

    @Test
    void countsOnlyFailedOrInFlightAttemptsAgainstTheEmailLimit() {
        var limiter = new AuthRequestLimiter(Clock.systemUTC(), 60, 10, 2, 10);
        var first = limiter.beginLogin("a@example.test");
        limiter.beginLogin("a@example.test");
        assertThatThrownBy(() -> limiter.beginLogin("a@example.test"))
                .isInstanceOf(AuthRequestLimiter.LimitExceeded.class);
        limiter.beginLogin("b@example.test");
        limiter.succeeded(first);
        limiter.beginLogin("a@example.test");
        assertThatThrownBy(() -> limiter.beginLogin("a@example.test"))
                .isInstanceOf(AuthRequestLimiter.LimitExceeded.class);
    }

    @Test
    void concurrentAttemptsCannotPassTheLimit() throws Exception {
        var limiter = new AuthRequestLimiter(Clock.systemUTC(), 60, 10, 3, 4);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var attempts = IntStream.range(0, 32).<Callable<Boolean>>mapToObj(ignored -> () -> {
                try {
                    limiter.beginLogin("a@example.test");
                    return true;
                } catch (AuthRequestLimiter.LimitExceeded error) {
                    return false;
                }
            }).toList();
            int accepted = 0;
            for (var result : pool.invokeAll(attempts)) {
                if (result.get()) {
                    accepted++;
                }
            }
            assertThat(accepted).isEqualTo(3);
        }
    }
}
