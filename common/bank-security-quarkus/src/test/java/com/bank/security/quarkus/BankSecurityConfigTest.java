package com.bank.security.quarkus;

import com.bank.security.JwtSettings;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fail-fast по секрету без запуска Quarkus: ровно та логика, которую вызывает {@link BankSecurityProducers}.
 * Что сервис не стартует по-настоящему (ранний вызов в {@link BankSecurityStartup}), проверяется запуском в B11.
 */
class BankSecurityConfigTest {

    private static Map<String, String> good() {
        Map<String, String> values = new HashMap<>();
        values.put(BankSecurityConfig.SECRET, TestTokens.TEST_SECRET_BASE64);
        return values;
    }

    @Test
    void goodSecret_defaultsForIssuerAndAudience() {
        JwtSettings settings = BankSecurityConfig.jwtSettings(Fakes.config(good()));

        assertThat(settings.issuer()).isEqualTo("xyzbank-authorization");
        assertThat(settings.audience()).isEqualTo("xyzbank");
    }

    @Test
    void configuredIssuerAndAudience_override() {
        Map<String, String> values = good();
        values.put(BankSecurityConfig.ISSUER, "other-issuer");
        values.put(BankSecurityConfig.AUDIENCE, "other-audience");

        JwtSettings settings = BankSecurityConfig.jwtSettings(Fakes.config(values));

        assertThat(settings.issuer()).isEqualTo("other-issuer");
        assertThat(settings.audience()).isEqualTo("other-audience");
    }

    @Test
    void settingsFromConfig_acceptTestTokens() {
        JwtSettings settings = BankSecurityConfig.jwtSettings(Fakes.config(good()));

        assertThat(new com.bank.security.JwtVerifier(settings).verify(TestTokens.user(7)).profileId()).isEqualTo(7L);
    }

    @Test
    void missingSecret_failsFast() {
        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(Fakes.config(Map.of())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET_KEY");
    }

    @Test
    void blankSecret_failsFast() {
        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(Fakes.config(Map.of(BankSecurityConfig.SECRET, "  "))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unexpandedPlaceholder_failsFast_withoutLeakingAnything() {
        // SmallRye Config бросает NoSuchElementException, если ${JWT_SECRET_KEY} не раскрыто
        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(
                Fakes.configThrowing(BankSecurityConfig.SECRET,
                        new NoSuchElementException("SRCFG00011: Could not expand value JWT_SECRET_KEY"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not configured");
    }

    @Test
    void literalPlaceholder_failsFast() {
        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(
                Fakes.config(Map.of(BankSecurityConfig.SECRET, "${JWT_SECRET_KEY}"))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void weakSecret_failsFast_andSecretNotInMessage() {
        String weak = java.util.Base64.getEncoder().encodeToString("short-secret".getBytes());

        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(Fakes.config(Map.of(BankSecurityConfig.SECRET, weak))))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).contains("too weak");
                    assertThat(e.getMessage()).doesNotContain(weak);
                    assertThat(e.getMessage()).doesNotContain("short-secret");
                });
    }

    @Test
    void secretThatIsNotBase64_failsFast_andSecretNotInMessage() {
        String notBase64 = "this is !!! not base64";

        assertThatThrownBy(() -> BankSecurityConfig.jwtSettings(Fakes.config(Map.of(BankSecurityConfig.SECRET, notBase64))))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(notBase64));
    }

    // ── public-paths ────────────────────────────────────────────────────────

    @Test
    void publicPaths_noProperty_defaultIsQPath() {
        PublicPaths paths = BankSecurityConfig.publicPaths(Fakes.config(Map.of()));

        assertThat(paths.patterns()).containsExactly("/q/**");
    }

    @Test
    void publicPaths_commaSeparatedList() {
        PublicPaths paths = BankSecurityConfig.publicPaths(Fakes.config(
                Map.of(BankSecurityConfig.PUBLIC_PATHS, "/api/v1/auth/login, GET:/api/v1/public-info/**")));

        assertThat(paths.patterns()).containsExactly("/api/v1/auth/login", "GET:/api/v1/public-info/**");
        assertThat(paths.matches("GET", "/q/health")).isFalse(); // заданный список заменяет значение по умолчанию
        assertThat(paths.matches("GET", "/api/v1/public-info/rates")).isTrue();
    }

    @Test
    void publicPaths_badEntry_failsFast() {
        assertThatThrownBy(() -> BankSecurityConfig.publicPaths(Fakes.config(
                Map.of(BankSecurityConfig.PUBLIC_PATHS, "/**"))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

