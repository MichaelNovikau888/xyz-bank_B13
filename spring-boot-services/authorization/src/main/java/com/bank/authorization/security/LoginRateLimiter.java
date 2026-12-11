package com.bank.authorization.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Лимит неудачных попыток входа: {@value #MAX_FAILURES} за {@code 15 минут} на email, дальше — 429.
 *
 * <p>Окно считается от первой неудачи. Хранится в памяти инстанса (Caffeine), не распределённо: при нескольких
 * инстансах сервиса лимит фактически умножается на их число — осознанное упрощение (design.md, B3).
 * Считаются попытки и для несуществующих email: иначе по 429 можно было бы узнавать, кто зарегистрирован.
 * Ключ — нормализованный email; размер кеша ограничен, чтобы перебор случайных email не раздувал память.
 */
@Component
public class LoginRateLimiter {

    public static final int MAX_FAILURES = 5;
    public static final Duration WINDOW = Duration.ofMinutes(15);
    private static final long MAX_TRACKED_KEYS = 100_000;

    private final Cache<String, AtomicInteger> failures;

    public LoginRateLimiter() {
        this(Ticker.systemTicker());
    }

    /** Для тестов: управляемые часы. */
    LoginRateLimiter(Ticker ticker) {
        this.failures = Caffeine.newBuilder()
                .expireAfterWrite(WINDOW)
                .maximumSize(MAX_TRACKED_KEYS)
                .ticker(ticker)
                .build();
    }

    /** Исчерпан ли лимит: следующая попытка должна получить 429. */
    public boolean isBlocked(String key) {
        AtomicInteger counter = failures.getIfPresent(key);
        return counter != null && counter.get() >= MAX_FAILURES;
    }

    /** Фиксирует неудачную попытку. Счётчик меняется внутри значения, поэтому окно не сдвигается. */
    public void recordFailure(String key) {
        failures.get(key, k -> new AtomicInteger()).incrementAndGet();
    }

    /** Успешный вход сбрасывает счётчик. */
    public void reset(String key) {
        failures.invalidate(key);
    }
}


