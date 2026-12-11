package com.bank.authorization.exception;

import org.springframework.http.HttpStatus;

/**
 * Ожидаемый отказ HTTP-входа. Код и текст фиксированные: ничего из запроса, токена или БД в сообщение
 * не попадает. Единственный тип, который обрабатывает {@link AuthExceptionHandler}.
 */
public class AuthApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String PROFILE_PENDING = "PROFILE_PENDING";
    public static final String ACCOUNT_BLOCKED = "ACCOUNT_BLOCKED";
    public static final String TOO_MANY_ATTEMPTS = "TOO_MANY_ATTEMPTS";
    // Коды общего вида SPEC §4.2 — для администрирования персонала (B5).
    public static final String BAD_REQUEST = "BAD_REQUEST";
    public static final String NOT_FOUND = "NOT_FOUND";
    public static final String CONFLICT = "CONFLICT";

    private final HttpStatus status;
    private final String code;

    public AuthApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    /** Нет такого пользователя ИЛИ неверный пароль — намеренно неразличимо (защита от перебора email). */
    public static AuthApiException invalidCredentials() {
        return new AuthApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS, "Invalid email or password");
    }

    public static AuthApiException profilePending() {
        return new AuthApiException(HttpStatus.CONFLICT, PROFILE_PENDING, "Client profile is not ready yet");
    }

    public static AuthApiException accountBlocked() {
        return new AuthApiException(HttpStatus.FORBIDDEN, ACCOUNT_BLOCKED, "Account is blocked");
    }

    /** 400: запрос не прошёл проверку. Текст — фиксированный, без значений из запроса. */
    public static AuthApiException badRequest(String message) {
        return new AuthApiException(HttpStatus.BAD_REQUEST, BAD_REQUEST, message);
    }

    /** 404: объект не найден. */
    public static AuthApiException notFound(String message) {
        return new AuthApiException(HttpStatus.NOT_FOUND, NOT_FOUND, message);
    }

    /** 409: действие противоречит текущему состоянию или правилам (дубль email, «последний ADMIN», «себе»). */
    public static AuthApiException conflict(String message) {
        return new AuthApiException(HttpStatus.CONFLICT, CONFLICT, message);
    }

    public static AuthApiException tooManyAttempts() {
        return new AuthApiException(HttpStatus.TOO_MANY_REQUESTS, TOO_MANY_ATTEMPTS,
                "Too many failed login attempts, try again later");
    }
}




