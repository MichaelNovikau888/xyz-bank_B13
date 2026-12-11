package com.bank.security;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;

import java.security.Key;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Выпуск access-токена по контракту SPEC §3. Используют authorization и {@code TestTokens}.
 * Потокобезопасен.
 */
public final class JwtIssuer {

    private final JwtSettings settings;
    private final Key key;
    private final Clock clock;

    public JwtIssuer(JwtSettings settings) {
        this(settings, Clock.systemUTC());
    }

    /** Конструктор с часами — для тестов (просроченные токены). */
    public JwtIssuer(JwtSettings settings, Clock clock) {
        this.settings = settings;
        this.key = Keys.hmacShaKeyFor(settings.secretBytes());
        this.clock = clock;
    }

    /**
     * @param userId    {@code users.id} → {@code sub}
     * @param profileId id профиля; обязателен для {@link Role#USER}; у персонала обычно {@code null}
     *                  (тогда claim в токен не пишется)
     * @param roles     хотя бы одна роль
     * @param ttl       время жизни, положительное
     * @throws IllegalArgumentException нарушен контракт токена
     */
    public String issue(String userId, Long profileId, Collection<Role> roles, Duration ttl) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("roles must not be empty");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("ttl must be positive");
        }
        Set<Role> roleSet = EnumSet.copyOf(roles);
        if (roleSet.contains(Role.USER) && profileId == null) {
            throw new IllegalArgumentException("profileId is required for ROLE_USER");
        }

        // Порядок фиксирован (по имени) — токены воспроизводимы в тестах.
        List<String> authorities = roleSet.stream()
                .sorted(Comparator.comparing(Role::name))
                .map(Role::authority)
                .toList();

        Instant now = clock.instant();
        JwtBuilder builder = Jwts.builder()
                .setSubject(userId)
                .setIssuer(settings.issuer())
                .setAudience(settings.audience())
                .setId(UUID.randomUUID().toString())
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plus(ttl)))
                .claim(TokenClaims.TYPE, TokenClaims.TYPE_ACCESS)
                .claim(TokenClaims.AUTHORITIES, authorities);
        if (profileId != null) {
            builder.claim(TokenClaims.PROFILE_ID, profileId);
        }
        // Алгоритм задаём явно: signWith(key) по длине ключа выбрал бы HS384 для секрета из 48 байт.
        return builder.signWith(key, SignatureAlgorithm.HS256).compact();
    }
}

