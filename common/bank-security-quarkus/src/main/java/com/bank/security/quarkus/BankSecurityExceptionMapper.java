package com.bank.security.quarkus;

import com.bank.security.AccessDeniedException;
import com.bank.security.UnauthorizedException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

/**
 * Превращает отказы безопасности из core в ответы по SPEC §4.2: {@link UnauthorizedException} → 401
 * ({@code WWW-Authenticate: Bearer}), {@link AccessDeniedException} → 403. Тело — {@link ApiError} с фиксированным
 * текстом: ни деталей токена, ни текста исключения.
 *
 * <p>JAX-RS не позволяет одному классу быть {@code ExceptionMapper} для двух типов, поэтому мапперов два
 * (вложенные {@code @Provider}); общая логика — в статических методах. Catch-all на {@code Exception} здесь нет
 * намеренно: он превращал бы чужие ошибки (и 403) в 500.
 */
public final class BankSecurityExceptionMapper {

    static final String UNAUTHORIZED_MESSAGE = "Authentication required";
    static final String ACCESS_DENIED_MESSAGE = "Access denied";

    private BankSecurityExceptionMapper() {
    }

    public static Response unauthorized() {
        return Response.status(401)
                .type(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .entity(ApiError.of(ApiError.UNAUTHORIZED, UNAUTHORIZED_MESSAGE).toJson())
                .build();
    }

    public static Response accessDenied() {
        return Response.status(403)
                .type(MediaType.APPLICATION_JSON)
                .entity(ApiError.of(ApiError.ACCESS_DENIED, ACCESS_DENIED_MESSAGE).toJson())
                .build();
    }

    /** {@link UnauthorizedException} → 401. */
    @Provider
    public static class Unauthorized implements ExceptionMapper<UnauthorizedException> {

        @Override
        public Response toResponse(UnauthorizedException exception) {
            return unauthorized();
        }
    }

    /** {@link AccessDeniedException} → 403. */
    @Provider
    public static class Forbidden implements ExceptionMapper<AccessDeniedException> {

        @Override
        public Response toResponse(AccessDeniedException exception) {
            return accessDenied();
        }
    }
}

