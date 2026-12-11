package com.bank.security;

/** Субъект аутентифицирован, но прав недостаточно → HTTP 403. В сообщении ничего из токена. */
public class AccessDeniedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AccessDeniedException(String message) {
        super(message);
    }
}

