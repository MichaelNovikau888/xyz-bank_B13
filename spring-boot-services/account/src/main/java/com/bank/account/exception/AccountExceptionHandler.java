package com.bank.account.exception;

import com.bank.account.exception.custom_exceptions.ValidationException;
import com.bank.security.spring.ApiError;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Доменные ошибки REST account в формате SPEC §4.2 (B7, D8).
 *
 * <p>401 и 403 здесь НЕ обрабатываются: их дают {@code AuthenticationEntryPoint} / {@code AccessDeniedHandler}
 * и {@code BankSecurityExceptionAdvice} из {@code bank-security-spring}. Поэтому — никакого
 * {@code @ExceptionHandler(Exception.class)}: он проглотил бы {@code AccessDeniedException} и превратил бы 403 в 500.
 *
 * <p>Не путать с {@link GlobalExceptionHandler}: тот — обычный компонент для Kafka-слушателей
 * ({@code toErrorCode}), а не MVC-advice.
 */
@RestControllerAdvice
public class AccountExceptionHandler {

    /**
     * Нет счёта. Сообщение одинаково для «нет такого» и «чужой» ({@code findByIdAndProfileId}) —
     * существование чужого объекта не раскрываем. Покрывает и {@code custom_exceptions.EntityNotFoundException}
     * (он наследует {@code jakarta.persistence.EntityNotFoundException}).
     */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(EntityNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiError.of("NOT_FOUND", e.getMessage()));
    }

    /**
     * Границы страницы, дубликат номера счёта/реквизитов (из валидатора). Покрывает и
     * {@code custom_exceptions.IllegalArgumentException}. Сообщения формирует сам account.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleBadRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiError.of("BAD_REQUEST", e.getMessage()));
    }

    /**
     * Доменные правила карт (B8): карта уже заблокирована, лимит карт на счёт, дневной лимит больше месячного,
     * разблокировка просроченной карты. Без этого обработчика {@code ValidationException} дала бы 500.
     */
    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<ApiError> handleDomainValidation(ValidationException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiError.of("BAD_REQUEST", e.getMessage()));
    }

    /** Ошибки {@code @Valid} тела запроса. Без значений полей в сообщении: в тексте только имена и правила. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .sorted()
                .reduce((a, b) -> a + "; " + b)
                .orElse("Validation failed");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiError.of("BAD_REQUEST", message));
    }
}
