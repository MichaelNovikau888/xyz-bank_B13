package com.bank.authorization.dto;

/**
 * Ответ успешного входа.
 *
 * @param tokenType всегда {@code Bearer}
 * @param expiresIn время жизни токена в секундах
 */
public record LoginResponse(String accessToken, String tokenType, long expiresIn, UserInfo user) {

    public static final String BEARER = "Bearer";

    /** Токен в {@code toString} не попадает. */
    @Override
    public String toString() {
        return "LoginResponse[accessToken=***, tokenType=" + tokenType + ", expiresIn=" + expiresIn + "]";
    }
}


