package com.bank.authorization.integration;

import com.bank.security.testing.TestTokens;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Базовый класс интеграционных тестов authorization-service.
 *
 * <p>Контейнеры — «синглтоны на весь JVM-прогон»: стартуют один раз в статическом блоке и живут до конца JVM
 * (их убирает Ryuk). Аннотации {@code @Testcontainers} / {@code @Container} здесь НЕЛЬЗЯ: расширение JUnit
 * останавливает static-контейнеры после каждого тестового класса, а Spring-контекст (один общий на все классы)
 * кешируется и продолжает смотреть на порты уже остановленных контейнеров.
 *
 * <p>Init-скрипт создаёт схему authorization до того, как Liquibase применяет changelog.
 *
 * <p>{@code @AutoConfigureMockMvc} стоит здесь, а не на отдельных классах: все тесты делят один Spring-контекст.
 * MockMvc идёт через всю цепочку фильтров безопасности, токены настоящие.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(AuthTestConfig.class)
public abstract class AbstractIntegrationTest {

    @SuppressWarnings("resource") // singleton: жизненным циклом управляет Ryuk, закрывать вручную нельзя
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:15-alpine"))
                    .withDatabaseName("testdb")
                    .withUsername("test")
                    .withPassword("test")
                    .withInitScript("db/init-authorization-schema.sql");

    @SuppressWarnings("resource")
    static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",          POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username",     POSTGRES::getUsername);
        registry.add("spring.datasource.password",     POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);

        // JWT: настройки сервиса = настройки, которыми TestTokens выпускает токены (SPEC B1/B2).
        // Секрета по умолчанию в application.yaml нет, поэтому без этих трёх строк контекст не стартует.
        registry.add("bank.security.jwt.secret",   () -> TestTokens.TEST_SECRET_BASE64);
        registry.add("bank.security.jwt.issuer",   () -> TestTokens.TEST_ISSUER);
        registry.add("bank.security.jwt.audience", () -> TestTokens.TEST_AUDIENCE);

        // Профиль local больше не активен по умолчанию (B3, п. 8) — всё нужное контексту задаём здесь.
        registry.add("spring.kafka.consumer.group-id",         () -> "authorization-group");
        registry.add("spring.kafka.consumer.auto-offset-reset", () -> "earliest");
        registry.add("spring.kafka.consumer.trusted-packages", () -> "com.bank.*");
        registry.add("spring.liquibase.default-schema",        () -> "authorization");
        registry.add("spring.liquibase.liquibase-schema",      () -> "authorization");
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> "\"authorization\"");
        registry.add("spring.jpa.hibernate.ddl-auto",          () -> "update");

        // Отключаем Kubernetes discovery
        registry.add("spring.cloud.kubernetes.enabled",           () -> "false");
        registry.add("spring.cloud.kubernetes.discovery.enabled", () -> "false");
        registry.add("spring.cloud.kubernetes.config.enabled",    () -> "false");
    }
}


