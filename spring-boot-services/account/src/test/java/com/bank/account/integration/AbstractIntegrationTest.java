package com.bank.account.integration;

import com.bank.security.testing.TestTokens;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Базовый класс интеграционных тестов account-service (B7, D9).
 *
 * <p>Контейнеры — «синглтоны на весь JVM-прогон»: стартуют один раз в статическом блоке и живут до конца JVM
 * (их убирает Ryuk). Аннотации {@code @Testcontainers} / {@code @Container} здесь НЕЛЬЗЯ: расширение JUnit
 * останавливает static-контейнеры после каждого тестового класса, а Spring-контекст (один общий на все классы)
 * кешируется и продолжает смотреть на порты уже остановленных контейнеров — Hikari и Kafka-консьюмер
 * бесконечно переподключаются к мёртвым портам, тесты зависают.
 *
 * <p>PostgreSQL 15 + Kafka 7.5 — те же версии, что в docker-compose.yml. Init-скрипт создаёт только схему
 * {@code account}: таблицы создаёт Liquibase, то есть миграции проверяются на реальной БД.
 *
 * <p>{@code @AutoConfigureMockMvc} стоит здесь, а не на отдельных классах: тогда все тесты делят один
 * Spring-контекст (второй контекст запустил бы второй OutboxRelayScheduler и второго Kafka-консьюмера на тех же
 * контейнерах). MockMvc идёт через всю цепочку фильтров безопасности — токены настоящие ({@link TestTokens}).
 * {@code context-path} ({@code /api/account}) в MockMvc не применяется: пути в тестах без него.
 *
 * <p>Профиль {@code test} не используется (его в account нет, находка №40): по умолчанию активен {@code local}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public abstract class AbstractIntegrationTest {

    @SuppressWarnings("resource") // singleton: жизненным циклом управляет Ryuk, закрывать вручную нельзя
    protected static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:15-alpine"))
                    .withDatabaseName("testdb")
                    .withUsername("test")
                    .withPassword("test")
                    .withInitScript("db/init-account-schema.sql");

    @SuppressWarnings("resource")
    protected static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        // Пробрасываем реальные порты контейнеров в Spring-контекст
        registry.add("spring.datasource.url",      POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);

        // JWT: настройки сервиса = настройки, которыми TestTokens выпускает токены (SPEC B1/B2).
        // Секрета по умолчанию в application.yaml нет, поэтому без этих трёх строк контекст не стартует.
        registry.add("bank.security.jwt.secret",   () -> TestTokens.TEST_SECRET_BASE64);
        registry.add("bank.security.jwt.issuer",   () -> TestTokens.TEST_ISSUER);
        registry.add("bank.security.jwt.audience", () -> TestTokens.TEST_AUDIENCE);

        // Отключаем Kubernetes discovery в тестах
        registry.add("spring.cloud.kubernetes.enabled", () -> "false");
        registry.add("spring.cloud.kubernetes.discovery.enabled", () -> "false");
        registry.add("spring.cloud.kubernetes.config.enabled", () -> "false");
    }
}

