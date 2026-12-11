package com.bank.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Единая проверка access-токена для authorization, Spring- и Quarkus-сервисов (SPEC §3).
 * Потокобезопасен.
 *
 * <p>Любая проблема с токеном → {@link UnauthorizedException} с одним и тем же общим сообщением:
 * причина (просрочен, чужая подпись, не тот aud…) клиенту не раскрывается и в логи не пишется.
 */
public final class JwtVerifier {

    private static final String BEARER_PREFIX = "bearer ";
    private static final String INVALID = "Invalid or expired token";

    private final JwtParser parser;

    public JwtVerifier(JwtSettings settings) {
        this.parser = Jwts.parserBuilder()
                .setSigningKey(Keys.hmacShaKeyFor(settings.secretBytes()))
                .requireIssuer(settings.issuer())
                .requireAudience(settings.audience())
                .build();
    }

    /**
     * @param bearerHeaderOrToken значение заголовка {@code Authorization: Bearer <jwt>} либо сам jwt
     * @return субъект из токена
     * @throws UnauthorizedException токена нет или он не прошёл проверку
     */
    public BankPrincipal verify(String bearerHeaderOrToken) {
        String token = stripBearer(bearerHeaderOrToken);
        try {
            Jws<Claims> jws = parser.parseClaimsJws(token);
            // jjwt проверяет подпись любым HMAC-алгоритмом, подходящим по длине ключа;
            // контракт разрешает только HS256 (ключ из 48 байт иначе принял бы и HS384).
            if (!TokenClaims.ALGORITHM.equals(jws.getHeader().getAlgorithm())) {
                throw new UnauthorizedException(INVALID);
            }
            return toPrincipal(jws.getBody());
        } catch (JwtException | IllegalArgumentException e) {
            // JwtException: подпись/срок/iss/aud/формат; IllegalArgumentException: мусор, неизвестная роль
            throw new UnauthorizedException(INVALID);
        }
    }

    private static BankPrincipal toPrincipal(Claims claims) {
        if (claims.getExpiration() == null) {
            throw new UnauthorizedException(INVALID);
        }
        if (!TokenClaims.TYPE_ACCESS.equals(claims.get(TokenClaims.TYPE, String.class))) {
            throw new UnauthorizedException(INVALID);
        }
        String userId = claims.getSubject();
        if (userId == null || userId.isBlank()) {
            throw new UnauthorizedException(INVALID);
        }

        Set<Role> roles = parseRoles(claims.get(TokenClaims.AUTHORITIES));
        Long profileId = parseProfileId(claims.get(TokenClaims.PROFILE_ID));
        if (roles.contains(Role.USER) && profileId == null) {
            throw new UnauthorizedException(INVALID);
        }
        return new BankPrincipal(userId, profileId, roles);
    }

    private static Set<Role> parseRoles(Object raw) {
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new UnauthorizedException(INVALID);
        }
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (Object item : new ArrayList<>(list)) {
            if (!(item instanceof String authority)) {
                throw new UnauthorizedException(INVALID);
            }
            roles.add(Role.fromAuthority(authority)); // неизвестная роль → IllegalArgumentException → 401
        }
        return roles;
    }

    private static Long parseProfileId(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Integer || raw instanceof Long) {
            return ((Number) raw).longValue();
        }
        throw new UnauthorizedException(INVALID);
    }

    private static String stripBearer(String value) {
        if (value == null || value.isBlank()) {
            throw new UnauthorizedException("Token is missing");
        }
        String token = value.trim();
        if (token.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            token = token.substring(BEARER_PREFIX.length()).trim();
        }
        if (token.isEmpty()) {
            throw new UnauthorizedException("Token is missing");
        }
        return token;
    }
}

