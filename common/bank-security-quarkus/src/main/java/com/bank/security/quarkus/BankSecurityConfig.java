package com.bank.security.quarkus;

import com.bank.security.JwtSettings;
import org.eclipse.microprofile.config.Config;

import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Чтение настроек безопасности (SPEC §4.6):
 * <pre>
 * bank.security.jwt.secret:   ${JWT_SECRET_KEY}          # Base64, ≥ 32 байт; значения по умолчанию нет
 * bank.security.jwt.issuer:   xyzbank-authorization      # по умолчанию так
 * bank.security.jwt.audience: xyzbank                    # по умолчанию так
 * bank.security.public-paths: /api/v1/auth/login,GET:/api/v1/public-info/**   # по умолчанию /q/**; заданный список его заменяет
 * </pre>
 * Ни одно сообщение об ошибке не содержит значения секрета.
 */
public final class BankSecurityConfig {

    public static final String SECRET = "bank.security.jwt.secret";
    public static final String ISSUER = "bank.security.jwt.issuer";
    public static final String AUDIENCE = "bank.security.jwt.audience";
    public static final String PUBLIC_PATHS = "bank.security.public-paths";

    static final String DEFAULT_ISSUER = "xyzbank-authorization";
    static final String DEFAULT_AUDIENCE = "xyzbank";

    private BankSecurityConfig() {
    }

    /**
     * @throws IllegalStateException секрет не задан, не Base64 или короче 32 байт (fail-fast при старте)
     */
    public static JwtSettings jwtSettings(Config config) {
        String secret;
        try {
            secret = config.getOptionalValue(SECRET, String.class).orElse(null);
        } catch (NoSuchElementException e) {
            // «${JWT_SECRET_KEY}» не раскрыто (переменной нет): для сервиса это «секрет не задан»
            secret = null;
        }
        String issuer = config.getOptionalValue(ISSUER, String.class).orElse(DEFAULT_ISSUER);
        String audience = config.getOptionalValue(AUDIENCE, String.class).orElse(DEFAULT_AUDIENCE);
        return new JwtSettings(secret, issuer, audience);
    }

    /**
     * @throws IllegalArgumentException элемент {@code bank.security.public-paths} не разобран
     */
    public static PublicPaths publicPaths(Config config) {
        Optional<String[]> configured = config.getOptionalValue(PUBLIC_PATHS, String[].class);
        List<String> entries = configured.map(Arrays::asList).orElse(List.of());
        return PublicPaths.of(entries);
    }
}

