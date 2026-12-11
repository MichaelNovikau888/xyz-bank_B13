package com.bank.security.testing;

import com.bank.security.JwtIssuer;
import com.bank.security.JwtSettings;
import com.bank.security.JwtVerifier;
import com.bank.security.Role;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/**
 * ТОЛЬКО ДЛЯ ТЕСТОВ. Единственный разрешённый способ получить токен в тестах сервисов (SPEC §0, п. 7):
 * токены выпускаются настоящим {@link JwtIssuer} по контракту §3, поэтому тест видит ровно то,
 * что увидит сервис в проде. Подключается в зависимостях сервисов со scope {@code test};
 * использовать в {@code src/main} запрещено.
 *
 * <p>Секрет ниже — одноразовый тестовый, нигде кроме тестов не применяется. Тестовый конфиг сервиса
 * должен задать {@code bank.security.jwt.secret=} {@link #TEST_SECRET_BASE64}, issuer и audience —
 * {@link #TEST_ISSUER} и {@link #TEST_AUDIENCE}.
 */
public final class TestTokens {

    /** Base64 от 48 случайных байт — тестовый секрет, общий для выпуска и проверки в тестах. */
    public static final String TEST_SECRET_BASE64 =
            "ElVJQ2NpQTm6h1r2CM1i733F4EUXpGyTQb/jDc+oG1leEVko+OcFKzgP9SPTeDUo";
    /** Другой секрет — для токенов с чужой подписью. */
    public static final String OTHER_SECRET_BASE64 =
            "p3WWlwF0FdERQFBeQiKNwUt5xoWOJ8S+QixFnIEhPK4+sSJV5PP7zlDHUUL6X0UL";
    public static final String TEST_ISSUER = "xyzbank-authorization";
    public static final String TEST_AUDIENCE = "xyzbank";

    public static final JwtSettings TEST_SETTINGS = new JwtSettings(TEST_SECRET_BASE64, TEST_ISSUER, TEST_AUDIENCE);

    private static final Duration TTL = Duration.ofMinutes(60);
    private static final long STAFF_NUMERIC_ID = 9_000L;

    private TestTokens() {
    }

    /** Токен клиента с заданным {@code profileId} ({@code sub} = {@code "user-<profileId>"}). */
    public static String user(long profileId) {
        return issuer().issue("user-" + profileId, profileId, List.of(Role.USER), TTL);
    }

    /** Токен операциониста (без {@code profileId}). */
    public static String operator() {
        return issuer().issue("operator-" + STAFF_NUMERIC_ID, null, List.of(Role.OPERATOR), TTL);
    }

    /** Токен администратора (без {@code profileId}). */
    public static String admin() {
        return issuer().issue("admin-" + STAFF_NUMERIC_ID, null, List.of(Role.ADMIN), TTL);
    }

    /** Просроченный токен роли ({@code profileId} = 1 для {@link Role#USER}). */
    public static String expired(Role role) {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        return new JwtIssuer(TEST_SETTINGS, twoHoursAgo).issue(subject(role), profileFor(role), List.of(role), TTL);
    }

    /** Токен роли, подписанный чужим секретом ({@code profileId} = 1 для {@link Role#USER}). */
    public static String signedWithOtherSecret(Role role) {
        JwtSettings other = new JwtSettings(OTHER_SECRET_BASE64, TEST_ISSUER, TEST_AUDIENCE);
        return new JwtIssuer(other).issue(subject(role), profileFor(role), List.of(role), TTL);
    }

    /** Значение заголовка {@code Authorization}. */
    public static String bearer(String token) {
        return "Bearer " + token;
    }

    /** Проверяющий с тестовыми настройками. */
    public static JwtVerifier verifier() {
        return new JwtVerifier(TEST_SETTINGS);
    }

    private static JwtIssuer issuer() {
        return new JwtIssuer(TEST_SETTINGS);
    }

    private static String subject(Role role) {
        return role.name().toLowerCase() + "-" + STAFF_NUMERIC_ID;
    }

    private static Long profileFor(Role role) {
        return role == Role.USER ? 1L : null;
    }
}

