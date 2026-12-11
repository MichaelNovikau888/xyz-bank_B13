package com.bank.authorization.exception;

import com.bank.security.spring.ApiError;
import jakarta.persistence.EntityExistsException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * Тело ошибки в формате SPEC §4.2: {@code {"code","message","timestamp"}}.
 * Обрабатываются {@link AuthApiException} (вход и администрирование, B3/B5), {@link EntityExistsException}
 * (занятый email при регистрации → 409 CONFLICT, B4) и два типа ошибок разбора запроса — они дают 400 в том же
 * формате (B5). Общего {@code @ExceptionHandler(Exception.class)} нет, иначе он перехватил бы 401/403 из
 * {@code bank-security-spring}.
 */
@RestControllerAdvice
public class AuthExceptionHandler {

    @ExceptionHandler(AuthApiException.class)
    public ResponseEntity<ApiError> onAuthApiException(AuthApiException e) {
        return ResponseEntity.status(e.getStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(e.getCode(), e.getMessage()));
    }

    /** Email уже зарегистрирован (проверка существования или уникальный индекс). Email в ответ не попадает. */
    @ExceptionHandler(EntityExistsException.class)
    public ResponseEntity<ApiError> onEntityExists(EntityExistsException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(AuthApiException.CONFLICT, "Email is already registered"));
    }

    /** {@code @Valid} не прошла: в сообщении только имена полей, значения (email, пароль) не попадают. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> onValidation(MethodArgumentNotValidException e) {
        String fields = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .sorted()
                .collect(Collectors.joining(", "));
        String message = fields.isEmpty() ? "Validation failed" : "Validation failed: " + fields;
        return badRequest(message);
    }

    /** Тело не разобрано (битый JSON, неизвестное поле, неверный тип). Текст ошибки Jackson наружу не уходит. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> onUnreadableBody() {
        return badRequest("Malformed request body");
    }

    private static ResponseEntity<ApiError> badRequest(String message) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(AuthApiException.BAD_REQUEST, message));
    }
}

