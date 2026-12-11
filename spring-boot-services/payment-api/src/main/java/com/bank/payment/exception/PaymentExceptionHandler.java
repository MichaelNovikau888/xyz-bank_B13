package com.bank.payment.exception;

import com.bank.security.spring.ApiError;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Доменные ошибки payment-api в формате SPEC §4.2.
 *
 * <p>401 и 403 здесь НЕ обрабатываются: их дают {@code AuthenticationEntryPoint} / {@code AccessDeniedHandler}
 * и {@code BankSecurityExceptionAdvice} из {@code bank-security-spring}. Поэтому — никакого
 * {@code @ExceptionHandler(Exception.class)}: он проглотил бы {@code AccessDeniedException} и превратил бы 403 в 500.
 * Ошибки валидации тела запроса ({@code @Valid}) и типов параметров остаются за стандартной обработкой Spring (400).
 */
@RestControllerAdvice
public class PaymentExceptionHandler {

    @ExceptionHandler(PaymentNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(PaymentNotFoundException e) {
        // фиксированный текст: не различаем «нет такого» и «чужой» (SPEC §4.2)
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiError.of("NOT_FOUND", "Payment not found"));
    }

    /** Сумма, пагинация и т.п.: сообщения этих исключений формирует сам payment-api. */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> handleBadRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiError.of("BAD_REQUEST", e.getMessage()));
    }
}

