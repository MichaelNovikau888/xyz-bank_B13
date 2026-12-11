package com.bank.authorization.utils;

import com.bank.security.BankPrincipal;
import com.bank.security.JwtIssuer;
import com.bank.security.JwtSettings;
import com.bank.security.JwtVerifier;
import com.bank.security.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Collection;

/**
 * Выпуск и проверка access-токена. Весь разбор и подпись — в {@code bank-security-core}
 * ({@link JwtIssuer}, {@link JwtVerifier}); собственного парсинга JWT здесь нет.
 *
 * <p>Claims строго по контракту SPEC §3: {@code sub}=userId, {@code profileId}, {@code authorities},
 * {@code typ}, {@code jti}, {@code iss}, {@code aud}. Время жизни — {@code JWT_TTL_MINUTES}
 * (по умолчанию 60).
 */
@Service
public class JwtTokenUtil {

    private final JwtIssuer issuer;
    private final JwtVerifier verifier;
    private final Duration ttl;

    public JwtTokenUtil(JwtSettings settings,
                        JwtVerifier verifier,
                        @Value("${bank.token.ttl-minutes:60}") long ttlMinutes) {
        if (ttlMinutes <= 0) {
            throw new IllegalStateException("JWT_TTL_MINUTES must be positive");
        }
        this.issuer = new JwtIssuer(settings);
        this.verifier = verifier;
        this.ttl = Duration.ofMinutes(ttlMinutes);
    }

    /**
     * @param userId    {@code users.id} → claim {@code sub}
     * @param profileId id профиля; обязателен для {@link Role#USER}, у персонала {@code null}
     * @param roles     хотя бы одна роль
     */
    public String generateToken(long userId, Long profileId, Collection<Role> roles) {
        return issuer.issue(String.valueOf(userId), profileId, roles, ttl);
    }

    /** Время жизни выданного токена в секундах (поле {@code expiresIn} ответа). */
    public long expiresInSeconds() {
        return ttl.toSeconds();
    }

    /**
     * Проверка токена ядром.
     *
     * @param bearerHeaderOrToken значение заголовка {@code Authorization} или сам токен
     * @throws com.bank.security.UnauthorizedException токен не прошёл проверку
     */
    public BankPrincipal verify(String bearerHeaderOrToken) {
        return verifier.verify(bearerHeaderOrToken);
    }
}


