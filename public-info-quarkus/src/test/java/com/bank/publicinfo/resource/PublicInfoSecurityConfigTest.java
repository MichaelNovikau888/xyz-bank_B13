package com.bank.publicinfo.resource;

import com.bank.security.quarkus.PublicPaths;
import com.bank.security.testing.TestTokens;
import jakarta.ws.rs.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Статическая проверка настроек безопасности public-info (SPEC §3, §4.6, приёмка B12; design B12, решения 6 и 10)
 * без запуска Quarkus: читается сам {@code application.properties}, список {@code bank.security.public-paths}
 * разбирается тем же {@link PublicPaths}, что и в сервисе, а пути ресурсов берутся из их настоящих {@code @Path}.
 * Так расхождение «путь в конфиге ≠ путь в коде» (design просил перечитать литеральные пути) ловится тестом, а не
 * глазами.
 *
 * <p>Поведение «нет секрета — сервис не стартует» обеспечивает {@code BankSecurityStartup} из bank-security-quarkus
 * (проверено в {@code BankSecurityConfigTest} модуля); здесь закрепляется, что секрет в сервисе задан без значения по
 * умолчанию.
 */
@DisplayName("public-info — настройки безопасности и public-paths в application.properties")
class PublicInfoSecurityConfigTest {

    private static final Properties PROPS = new Properties();
    private static PublicPaths publicPaths;
    private static List<String> entries;

    @BeforeAll
    static void load() throws IOException {
        try (InputStream in = PublicInfoSecurityConfigTest.class.getResourceAsStream("/application.properties")) {
            assertThat(in).as("application.properties на classpath").isNotNull();
            PROPS.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        String raw = PROPS.getProperty("bank.security.public-paths");
        assertThat(raw).as("bank.security.public-paths задан").isNotBlank();
        entries = Arrays.stream(raw.split(",")).map(String::trim).toList();
        publicPaths = PublicPaths.of(entries);
    }

    private static String pathOf(Class<?> resource) {
        return resource.getAnnotation(Path.class).value();
    }

    // ── Секрет и тестовые значения ───────────────────────────────────────────

    @Test
    @DisplayName("Секрет JWT берётся из JWT_SECRET_KEY без значения по умолчанию")
    void secret_hasNoDefault() {
        assertThat(PROPS.getProperty("bank.security.jwt.secret")).isEqualTo("${JWT_SECRET_KEY}");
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

    // ── Форма списка public-paths ────────────────────────────────────────────

    @Test
    @DisplayName("Список: пять записей «GET:<путь>/**» и отдельный /q/** (непустой список заменяет дефолт)")
    void publicPaths_shape() {
        assertThat(entries).hasSize(6);
        assertThat(entries).contains("/q/**");
        assertThat(entries.stream().filter(e -> !e.equals("/q/**")))
                .as("все остальные элементы ограничены методом GET")
                .allMatch(e -> e.startsWith("GET:/") && e.endsWith("/**"));
        assertThat(entries).as("голых шаблонов без метода нет, кроме /q/**")
                .noneMatch(e -> e.startsWith("/") && !e.equals("/q/**"));
    }

    // ── Литеральные пути ресурсов (из @Path, не из примера в design) ─────────

    @Test
    @DisplayName("Пять справочников: путь из @Path покрыт «GET:…/**» — список и по id доступны без токена")
    void referenceResources_readIsPublic() {
        List<Class<?>> resources = List.of(ATMResource.class, BankDetailsResource.class, BranchResource.class,
                CertificateResource.class, LicenseResource.class);
        for (Class<?> resource : resources) {
            String base = pathOf(resource);
            assertThat(entries).as("запись для " + resource.getSimpleName()).contains("GET:" + base + "/**");
            assertThat(publicPaths.matches("GET", base)).as("GET " + base).isTrue();
            assertThat(publicPaths.matches("GET", base + "/5")).as("GET " + base + "/5").isTrue();
        }
    }

    @Test
    @DisplayName("Пять справочников: POST/PUT/PATCH/DELETE/HEAD/OPTIONS на тех же путях — не публичны")
    void referenceResources_nonGetIsNotPublic() {
        List<Class<?>> resources = List.of(ATMResource.class, BankDetailsResource.class, BranchResource.class,
                CertificateResource.class, LicenseResource.class);
        for (Class<?> resource : resources) {
            String base = pathOf(resource);
            for (String method : List.of("POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")) {
                assertThat(publicPaths.matches(method, base)).as(method + " " + base).isFalse();
                assertThat(publicPaths.matches(method, base + "/5")).as(method + " " + base + "/5").isFalse();
            }
        }
    }

    @Test
    @DisplayName("AuditResource не публичен ни на одном методе и ни на одном из своих путей")
    void auditResource_isNeverPublic() {
        String base = pathOf(AuditResource.class);
        for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
            assertThat(publicPaths.matches(method, base)).as(method + " " + base).isFalse();
            assertThat(publicPaths.matches(method, base + "/1")).as(method + " " + base + "/1").isFalse();
            assertThat(publicPaths.matches(method, base + "/by-entity-type")).isFalse();
            assertThat(publicPaths.matches(method, base + "/by-entity-json")).isFalse();
        }
    }

    @Test
    @DisplayName("Запрет по умолчанию: соседние и «хитрые» пути не публичны, /q/** открыт")
    void defaultDeny_andQuarkusEndpoints() {
        assertThat(publicPaths.matches("GET", "/q/health")).isTrue();
        assertThat(publicPaths.matches("GET", "/q/metrics")).isTrue();
        assertThat(publicPaths.matches("GET", "/api/public-info")).isFalse();
        assertThat(publicPaths.matches("GET", "/api/public-info/atmsX")).isFalse();
        assertThat(publicPaths.matches("GET", "/api/public-info/unknown")).isFalse();
        // нормализация пути не должна превращать закрытый путь в открытый
        assertThat(publicPaths.matches("GET", pathOf(BranchResource.class) + "/../audits")).isFalse();
        assertThat(publicPaths.matches("GET", pathOf(BranchResource.class) + "/%2e%2e/audits")).isFalse();
    }
}


