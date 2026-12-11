package com.bank.security;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import java.security.Key;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import com.bank.security.testing.TestTokens;

/**
 * Тестовый помощник ЯДРА: собирает заведомо НЕВАЛИДНЫЕ токены, которые {@link JwtIssuer} выпустить не даст
 * (нет authorities, typ≠access, другой алгоритм…). Лежит в src/test ядра и наружу не публикуется;
 * тесты сервисов пользуются только {@code TestTokens} (SPEC §0, п. 7).
 */
final class RawTokens {

    private RawTokens() {
    }

    /** Валидный набор claim'ов USER с profileId=7; тест затем портит что-то одно. */
    static JwtBuilder validUserBuilder() {
        Instant now = Instant.now();
        return Jwts.builder()
                .setSubject("user-7")
                .setIssuer(TestTokens.TEST_ISSUER)
                .setAudience(TestTokens.TEST_AUDIENCE)
                .setId("jti-1")
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plusSeconds(600)))
                .claim(TokenClaims.TYPE, TokenClaims.TYPE_ACCESS)
                .claim(TokenClaims.AUTHORITIES, List.of("ROLE_USER"))
                .claim(TokenClaims.PROFILE_ID, 7L);
    }

    static String sign(JwtBuilder builder) {
        return sign(builder, SignatureAlgorithm.HS256);
    }

    static String sign(JwtBuilder builder, SignatureAlgorithm alg) {
        Key key = alg == SignatureAlgorithm.HS256
                ? Keys.hmacShaKeyFor(Base64.getDecoder().decode(TestTokens.TEST_SECRET_BASE64))
                : Keys.secretKeyFor(alg); // HS384/HS512: нужен ключ длиннее тестового секрета
        return builder.signWith(key, alg).compact();
    }
}

