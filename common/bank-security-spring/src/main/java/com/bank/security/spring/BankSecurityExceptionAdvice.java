package com.bank.security.spring;

import com.bank.security.UnauthorizedException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Превращает отказы безопасности, брошенные ВНУТРИ контроллера, в 401/403 по SPEC §4.2.
 *
 * <p>Нужен потому, что отказ {@code @PreAuthorize} — исключение из метода контроллера: его первым видят
 * {@code @ExceptionHandler}'ы приложения, и любой catch-all сервиса превратил бы 403 в 500. Приоритет
 * {@code HIGHEST_PRECEDENCE} ставит этот обработчик перед сервисными. Сервисам не нужен
 * {@code @ExceptionHandler(Exception.class)}.
 *
 * <ul>
 *   <li>{@code AccessDeniedException} (Spring и core) → 403; если субъект анонимный — 401 (как это сделал бы
 *       {@code ExceptionTranslationFilter});</li>
 *   <li>{@code AuthenticationException} и {@code UnauthorizedException} из core → 401.</li>
 * </ul>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class BankSecurityExceptionAdvice {

    private static final AuthenticationTrustResolver TRUST_RESOLVER = new AuthenticationTrustResolverImpl();

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ApiError> onSpringAccessDenied() {
        return accessDenied();
    }

    @ExceptionHandler(com.bank.security.AccessDeniedException.class)
    public ResponseEntity<ApiError> onCoreAccessDenied() {
        return accessDenied();
    }

    @ExceptionHandler({AuthenticationException.class, UnauthorizedException.class})
    public ResponseEntity<ApiError> onUnauthorized() {
        return unauthorized();
    }

    private static ResponseEntity<ApiError> accessDenied() {
        if (isAnonymous()) {
            return unauthorized();
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body(ApiError.of(ApiError.ACCESS_DENIED, BankAccessDeniedHandler.MESSAGE));
    }

    private static ResponseEntity<ApiError> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .body(ApiError.of(ApiError.UNAUTHORIZED, BankAuthenticationEntryPoint.MESSAGE));
    }

    private static boolean isAnonymous() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication == null || TRUST_RESOLVER.isAnonymous(authentication);
    }
}

