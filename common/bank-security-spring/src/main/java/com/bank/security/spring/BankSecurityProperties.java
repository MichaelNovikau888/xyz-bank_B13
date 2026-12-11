package com.bank.security.spring;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Настройки безопасности сервиса (SPEC §4.6).
 *
 * <pre>
 * bank.security.jwt.secret:   ${JWT_SECRET_KEY}          # Base64, ≥ 32 байт; значения по умолчанию нет
 * bank.security.jwt.issuer:   xyzbank-authorization
 * bank.security.jwt.audience: xyzbank
 * bank.security.public-paths: /api/v1/auth/login,GET:/api/v1/public-info/**
 * </pre>
 *
 * Элемент {@code public-paths} — Ant-паттерн ({@code /a/**}) либо {@code МЕТОД:ПАТТЕРН}.
 * Секрет в {@code toString} не попадает (метод не переопределён, поля с секретом наружу не печатаются).
 */
@ConfigurationProperties(prefix = "bank.security")
public class BankSecurityProperties {

    private final Jwt jwt = new Jwt();
    private List<String> publicPaths = new ArrayList<>();

    public Jwt getJwt() {
        return jwt;
    }

    public List<String> getPublicPaths() {
        return publicPaths;
    }

    public void setPublicPaths(List<String> publicPaths) {
        this.publicPaths = publicPaths == null ? new ArrayList<>() : new ArrayList<>(publicPaths);
    }

    public static class Jwt {

        /** Base64 от ≥ 32 байт. Значения по умолчанию нет: сервис без секрета не стартует (fail-fast). */
        private String secret;
        private String issuer = "xyzbank-authorization";
        private String audience = "xyzbank";

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }
    }
}

