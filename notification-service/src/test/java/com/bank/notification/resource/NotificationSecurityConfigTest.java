package com.bank.notification.resource;

import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Статическая проверка настроек безопасности notification-service (SPEC §3, §4.6, приёмка B12) без запуска Quarkus:
 * читается сам {@code application.properties}. Поведение «нет секрета — сервис не стартует» обеспечивает
 * {@code BankSecurityStartup} из bank-security-quarkus (проверено в {@code BankSecurityConfigTest} модуля);
 * здесь закрепляется то, что в самом сервисе секрет задан без значения по умолчанию, а публичных путей сверх
 * {@code /q/**} нет.
 */
@DisplayName("notification-service — настройки безопасности в application.properties")
class NotificationSecurityConfigTest {

    private static final Properties PROPS = new Properties();

    @BeforeAll
    static void load() throws IOException {
        try (InputStream in = NotificationSecurityConfigTest.class.getResourceAsStream("/application.properties")) {
            assertThat(in).as("application.properties на classpath").isNotNull();
            PROPS.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    @DisplayName("Секрет JWT берётся из JWT_SECRET_KEY без значения по умолчанию")
    void secret_hasNoDefault() {
        assertThat(PROPS.getProperty("bank.security.jwt.secret")).isEqualTo("${JWT_SECRET_KEY}");
        // ни в каком профиле, кроме test, секрета с литеральным значением быть не должно
        for (String name : PROPS.stringPropertyNames()) {
            if (name.endsWith("bank.security.jwt.secret") && !name.equals("bank.security.jwt.secret")) {
                assertThat(name).as("секрет в профиле, отличном от test").isEqualTo("%test.bank.security.jwt.secret");
            }
        }
    }

    @Test
    @DisplayName("Тестовый секрет, issuer и audience совпадают с TestTokens")
    void testProfile_matchesTestTokens() {
        assertThat(PROPS.getProperty("%test.bank.security.jwt.secret")).isEqualTo(TestTokens.TEST_SECRET_BASE64);
        assertThat(PROPS.getProperty("bank.security.jwt.issuer")).isEqualTo(TestTokens.TEST_ISSUER);
        assertThat(PROPS.getProperty("bank.security.jwt.audience")).isEqualTo(TestTokens.TEST_AUDIENCE);
    }

    @Test
    @DisplayName("bank.security.public-paths не задан: публичен только /q/** (значение по умолчанию модуля)")
    void publicPaths_notConfigured() {
        assertThat(PROPS.stringPropertyNames())
                .noneMatch(name -> name.endsWith("bank.security.public-paths"));
    }
}


