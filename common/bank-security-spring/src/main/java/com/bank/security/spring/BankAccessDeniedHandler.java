package com.bank.security.spring;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

/** 403 {@code ACCESS_DENIED}: субъект аутентифицирован, но прав недостаточно (SPEC §4.2). */
public class BankAccessDeniedHandler implements AccessDeniedHandler {

    static final String MESSAGE = "Access denied";

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        ApiError.write(response, HttpServletResponse.SC_FORBIDDEN, ApiError.of(ApiError.ACCESS_DENIED, MESSAGE));
    }
}

