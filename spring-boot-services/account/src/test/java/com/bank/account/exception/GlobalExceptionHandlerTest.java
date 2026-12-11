package com.bank.account.exception;

import com.bank.account.exception.custom_exceptions.DataAccessException;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.exception.custom_exceptions.JsonProcessingException;
import com.bank.account.exception.custom_exceptions.SecurityException;
import com.bank.account.exception.custom_exceptions.ValidationException;
import com.bank.account.exception.error_dto.ErrorResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
    }

    // ── handleException ──────────────────────────────────────────────────────

    @Test
    void handleException_entityNotFound_returnsEntityNotFoundCode() {
        ErrorResponse response = handler.handleException(new EntityNotFoundException("not found"));
        assertThat(response.getErrorCode()).isEqualTo("ENTITY_NOT_FOUND");
        assertThat(response.getMessage()).isEqualTo("not found");
    }

    @Test
    void handleException_validationException_returnsValidationErrorCode() {
        ErrorResponse response = handler.handleException(new ValidationException("invalid input"));
        assertThat(response.getErrorCode()).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void handleException_dataAccessException_returnsDataAccessErrorCode() {
        ErrorResponse response = handler.handleException(new DataAccessException("db error"));
        assertThat(response.getErrorCode()).isEqualTo("DATA_ACCESS_ERROR");
    }

    @Test
    void handleException_illegalArgumentException_returnsIllegalArgumentCode() {
        ErrorResponse response = handler.handleException(
                new com.bank.account.exception.custom_exceptions.IllegalArgumentException("bad arg"));
        assertThat(response.getErrorCode()).isEqualTo("ILLEGAL_ARGUMENT");
    }

    @Test
    void handleException_jsonProcessingException_returnsJsonParsingErrorCode() {
        ErrorResponse response = handler.handleException(new JsonProcessingException("json error"));
        assertThat(response.getErrorCode()).isEqualTo("JSON_PARSING_ERROR");
    }

    @Test
    void handleException_securityException_returnsSecurityExceptionCode() {
        ErrorResponse response = handler.handleException(new SecurityException("bad token"));
        assertThat(response.getErrorCode()).isEqualTo("SECURITY_EXCEPTION");
    }

    @Test
    void handleException_unknownException_returnsInternalErrorCode() {
        ErrorResponse response = handler.handleException(new RuntimeException("unexpected"));
        assertThat(response.getErrorCode()).isEqualTo("INTERNAL_ERROR");
    }

    // ── toErrorCode ───────────────────────────────────────────────────────────

    @Test
    void toErrorCode_entityNotFound_returnsNotFound() {
        assertThat(handler.toErrorCode(new EntityNotFoundException("x"))).isEqualTo("NOT_FOUND");
    }

    @Test
    void toErrorCode_validationException_returnsValidationError() {
        assertThat(handler.toErrorCode(new ValidationException("x"))).isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void toErrorCode_dataAccessException_returnsInternalError() {
        assertThat(handler.toErrorCode(new DataAccessException("x"))).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void toErrorCode_illegalArgumentException_returnsValidationError() {
        assertThat(handler.toErrorCode(
                new com.bank.account.exception.custom_exceptions.IllegalArgumentException("x")))
                .isEqualTo("VALIDATION_ERROR");
    }

    @Test
    void toErrorCode_jsonProcessingException_returnsInternalError() {
        assertThat(handler.toErrorCode(new JsonProcessingException("x"))).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    void toErrorCode_securityException_returnsUnauthorized() {
        assertThat(handler.toErrorCode(new SecurityException("x"))).isEqualTo("UNAUTHORIZED");
    }

    // B7 (D3): отказы проверки токена в Kafka-слушателях — исключения bank-security-core

    @Test
    void toErrorCode_coreUnauthorizedException_returnsUnauthorized() {
        assertThat(handler.toErrorCode(new com.bank.security.UnauthorizedException("Invalid or expired token")))
                .isEqualTo("UNAUTHORIZED");
    }

    @Test
    void toErrorCode_coreAccessDeniedException_returnsAccessDenied() {
        assertThat(handler.toErrorCode(new com.bank.security.AccessDeniedException("Access denied")))
                .isEqualTo("ACCESS_DENIED");
    }

    @Test
    void toErrorCode_unknownException_returnsInternalError() {
        assertThat(handler.toErrorCode(new RuntimeException("x"))).isEqualTo("INTERNAL_ERROR");
    }
}



