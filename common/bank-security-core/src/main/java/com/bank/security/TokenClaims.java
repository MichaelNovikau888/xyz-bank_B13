package com.bank.security;

/** Имена claim'ов и значения контракта токена (SPEC §3). */
public final class TokenClaims {

    public static final String SUBJECT = "sub";
    public static final String ISSUER = "iss";
    public static final String AUDIENCE = "aud";
    public static final String ISSUED_AT = "iat";
    public static final String EXPIRATION = "exp";
    public static final String JWT_ID = "jti";

    /** id профиля клиента (число). Отсутствует у персонала. */
    public static final String PROFILE_ID = "profileId";
    /** Массив строк {@code ROLE_*}. */
    public static final String AUTHORITIES = "authorities";
    /** Тип токена (claim payload, не заголовок). */
    public static final String TYPE = "typ";

    public static final String TYPE_ACCESS = "access";
    /** Единственный допустимый алгоритм подписи. */
    public static final String ALGORITHM = "HS256";

    private TokenClaims() {
    }
}

