package com.bank.security.spring;

import com.bank.security.JwtVerifier;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Секрет не задан, не Base64 или короче 32 байт — контекст не стартует (fail-fast).
 * Запускается настоящее Spring Boot-приложение; первый тест — контрольный: с правильным секретом оно стартует,
 * значит остальные падают именно из-за секрета, а не из-за окружения теста.
 */
class StartupFailureTest {

    private static ConfigurableApplicationContext start(String... properties) {
        return new SpringApplicationBuilder(TestApp.class)
                .web(WebApplicationType.SERVLET)
                .properties("server.port=0", "spring.main.banner-mode=off")
                .properties(properties)
                .run();
    }

    @Test
    void withValidSecret_contextStarts() {
        try (ConfigurableApplicationContext context = start(
                "bank.security.jwt.secret=" + TestTokens.TEST_SECRET_BASE64)) {
            assertThat(context.getBean(JwtVerifier.class)).isNotNull();
        }
    }

    @Test
    void missingSecret_contextDoesNotStart() {
        assertThatThrownBy(() -> start())
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT secret is not configured");
    }

    @Test
    void blankSecret_contextDoesNotStart() {
        assertThatThrownBy(() -> start("bank.security.jwt.secret="))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT secret is not configured");
    }

    @Test
    void shortSecret_contextDoesNotStart_andMessageDoesNotLeakSecret() {
        String shortSecret = "c2hvcnQ="; // Base64 от «short» — 5 байт
        assertThatThrownBy(() -> start("bank.security.jwt.secret=" + shortSecret))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("too weak")
                .hasMessageNotContaining(shortSecret);
    }

    @Test
    void notBase64Secret_contextDoesNotStart() {
        assertThatThrownBy(() -> start("bank.security.jwt.secret=%%%not-base64%%%"))
                .rootCause()
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Base64");
    }

    @Test
    void invalidPublicPathEntry_contextDoesNotStart() {
        assertThatThrownBy(() -> start(
                "bank.security.jwt.secret=" + TestTokens.TEST_SECRET_BASE64,
                "bank.security.public-paths=/**"))
                .rootCause()
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("public-paths");
    }
}

