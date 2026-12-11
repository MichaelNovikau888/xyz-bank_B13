package com.bank.authorization.security;

import com.github.benmanes.caffeine.cache.Ticker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("LoginRateLimiter — 5 неудач за 15 минут на email")
class LoginRateLimiterTest {

    private final AtomicLong nanos = new AtomicLong();
    private LoginRateLimiter limiter;

    @BeforeEach
    void setUp() {
        Ticker ticker = nanos::get;
        limiter = new LoginRateLimiter(ticker);
    }

    private void advanceMinutes(long minutes) {
        nanos.addAndGet(TimeUnit.MINUTES.toNanos(minutes));
    }

    private void fail(String key, int times) {
        for (int i = 0; i < times; i++) {
            limiter.recordFailure(key);
        }
    }

    @Test
    @DisplayName("После 4 неудач ещё не заблокирован, после 5 — заблокирован")
    void blocksAfterFiveFailures() {
        fail("a@example.test", 4);
        assertThat(limiter.isBlocked("a@example.test")).isFalse();

        limiter.recordFailure("a@example.test");
        assertThat(limiter.isBlocked("a@example.test")).isTrue();
    }

    @Test
    @DisplayName("Счётчик ведётся отдельно на каждый email")
    void countersAreIndependentPerEmail() {
        fail("a@example.test", 5);

        assertThat(limiter.isBlocked("a@example.test")).isTrue();
        assertThat(limiter.isBlocked("b@example.test")).isFalse();
    }

    @Test
    @DisplayName("Окно 15 минут: до его конца блок держится, после — снимается")
    void blockExpiresAfterWindow() {
        fail("a@example.test", 5);

        advanceMinutes(14);
        assertThat(limiter.isBlocked("a@example.test")).isTrue();

        advanceMinutes(2);
        assertThat(limiter.isBlocked("a@example.test")).isFalse();
    }

    @Test
    @DisplayName("Окно считается от первой неудачи и не сдвигается следующими")
    void windowIsNotExtendedByLaterFailures() {
        limiter.recordFailure("a@example.test");
        advanceMinutes(10);
        fail("a@example.test", 4);
        assertThat(limiter.isBlocked("a@example.test")).isTrue();

        advanceMinutes(6); // 16 минут от первой неудачи
        assertThat(limiter.isBlocked("a@example.test")).isFalse();
    }

    @Test
    @DisplayName("Успешный вход сбрасывает счётчик")
    void resetClearsCounter() {
        fail("a@example.test", 5);

        limiter.reset("a@example.test");

        assertThat(limiter.isBlocked("a@example.test")).isFalse();
    }
}


