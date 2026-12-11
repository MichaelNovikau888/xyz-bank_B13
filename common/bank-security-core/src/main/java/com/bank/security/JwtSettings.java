package com.bank.security;

import java.util.Base64;

/**
 * Настройки подписи/проверки токена.
 *
 * @param secretBase64 Base64 от не менее чем 32 случайных байт ({@code openssl rand -base64 48});
 *                     одинаков для authorization и всех проверяющих сервисов
 * @param issuer       ожидаемый {@code iss} (по умолчанию в проекте {@code xyzbank-authorization})
 * @param audience     ожидаемый {@code aud} (по умолчанию в проекте {@code xyzbank})
 */
public record JwtSettings(String secretBase64, String issuer, String audience) {

    /** Минимальная длина секрета в байтах после Base64-декодирования (256 бит). */
    public static final int MIN_SECRET_BYTES = 32;

    /**
     * @throws IllegalStateException секрет не задан, не Base64 или короче 32 байт
     *                               (fail-fast при старте сервиса; значение секрета в сообщение не попадает)
     */
    public JwtSettings {
        // "${...}" — Spring не подставил переменную и передал placeholder буквально; для сервиса это «не задан».
        // Символов "$" и "{" в алфавите Base64 нет, так что настоящий секрет под это условие не попадёт.
        if (secretBase64 == null || secretBase64.isBlank() || secretBase64.trim().startsWith("${")) {
            throw new IllegalStateException("JWT secret is not configured (set JWT_SECRET_KEY)");
        }
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalStateException("JWT issuer is not configured");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalStateException("JWT audience is not configured");
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(secretBase64.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("JWT secret must be Base64-encoded");
        }
        if (decoded.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT secret is too weak: need at least " + MIN_SECRET_BYTES + " bytes after Base64 decoding");
        }
    }

    /** Декодированный секрет. Каждый вызов возвращает новую копию. */
    byte[] secretBytes() {
        return Base64.getDecoder().decode(secretBase64.trim());
    }

    /** Секрет в {@code toString} не выводится. */
    @Override
    public String toString() {
        return "JwtSettings[secretBase64=***, issuer=" + issuer + ", audience=" + audience + "]";
    }
}
