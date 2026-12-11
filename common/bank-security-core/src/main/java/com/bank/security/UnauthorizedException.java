package com.bank.security;

/** Токена нет или он невалиден → HTTP 401. В сообщении ничего из токена. */
public class UnauthorizedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public UnauthorizedException(String message) {
        super(message);
    }
}

