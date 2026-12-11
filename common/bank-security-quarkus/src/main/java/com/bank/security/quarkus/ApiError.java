package com.bank.security.quarkus;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Тело ошибки безопасности (SPEC §4.2):
 * {@code {"code":"ACCESS_DENIED","message":"…","timestamp":"2026-12-01T10:00:00Z"}}.
 * В {@code message} — только фиксированный текст: ни деталей токена, ни внутренних исключений.
 *
 * <p>JSON собирается вручную: тело не зависит от того, какой JSON-провайдер подключён в сервисе
 * (и не требует регистрации рефлексии для native-сборки). Сервисный {@code ExceptionMapper} для доменных
 * ошибок может пользоваться тем же классом, чтобы формат был единым с Spring-сервисами.
 */
public record ApiError(String code, String message, String timestamp) {

    public static final String UNAUTHORIZED = "UNAUTHORIZED";
    public static final String ACCESS_DENIED = "ACCESS_DENIED";

    public static ApiError of(String code, String message) {
        return new ApiError(code, message, Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
    }

    public String toJson() {
        return "{\"code\":\"" + escape(code) + "\",\"message\":\"" + escape(message)
                + "\",\"timestamp\":\"" + escape(timestamp) + "\"}";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 8);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}

