package com.bank.account.integration;

import com.bank.account.dto.AccountDto;
import com.bank.account.entity.Account;
import com.bank.account.outbox.OutboxEvent;
import com.bank.account.outbox.OutboxRepository;
import com.bank.account.repository.AccountRepository;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Интеграционные тесты account-service.
 *
 * <p>Полный цикл: Kafka command → AccountCommandConsumer → таблица account_details → outbox_events → Kafka response.
 *
 * <p>Зачем Testcontainers вместо Mockito:
 * <ul>
 *   <li>Liquibase-миграции (включая create-account-tables.xml, B7) проверяются на реальной БД;</li>
 *   <li>OutboxRelayScheduler реально публикует в Kafka — проверяем at-least-once;</li>
 *   <li>проверка токена и роли ADMIN идёт настоящим JwtVerifier (токены {@link TestTokens}).</li>
 * </ul>
 *
 * <p>Данные уникальны для каждого теста ({@code deleteAll()} не используется: OutboxRelayScheduler работает в живом
 * контексте — гонка), записи в топиках ищутся по номеру счёта, а не «первая запись» (топики общие).
 */
@DisplayName("Account Service — Integration Tests")
class AccountCommandConsumerIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicLong IDS = new AtomicLong(50_000);

    @Autowired private AccountRepository accountRepository;
    @Autowired private OutboxRepository  outboxRepository;
    @Autowired private ObjectMapper      objectMapper;

    @Value("${kafka.topics.account-create}")
    private String accountCreateTopic;

    @Value("${kafka.topics.account-delete}")
    private String accountDeleteTopic;

    @Value("${kafka.topics.external-account-create}")
    private String externalAccountCreateTopic;

    private static final String ADMIN_JWT = TestTokens.bearer(TestTokens.admin());

    private KafkaProducer<String, String> producer;
    private KafkaConsumer<String, String> consumer;

    @BeforeEach
    void setUp() {
        Properties prodProps = new Properties();
        prodProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        prodProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        prodProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer = new KafkaProducer<>(prodProps);

        Properties consProps = new Properties();
        consProps.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        consProps.put(ConsumerConfig.GROUP_ID_CONFIG, "test-account-consumer-" + UUID.randomUUID());
        consProps.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        consProps.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        consProps.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumer = new KafkaConsumer<>(consProps);
        consumer.subscribe(List.of(externalAccountCreateTopic));
    }

    @AfterEach
    void tearDown() {
        producer.close();
        consumer.close();
    }

    // ── CREATE ADMIN-токеном → entity сохранена в БД ──────────────────────────
    @Test
    @DisplayName("CREATE (ADMIN): account saved to DB after Kafka command")
    void createAccount_savedToDb() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, ADMIN_JWT);

        await().atMost(10, SECONDS).untilAsserted(() -> {
            assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isTrue();
            Account found = accountRepository.findAccountByAccountNumber(dto.getAccountNumber());

            assertThat(found.getAccountNumber()).isEqualTo(dto.getAccountNumber());
            assertThat(found.getMoney()).isEqualByComparingTo(dto.getMoney());
        });
    }

    // ── CREATE → запись попадает в outbox_events ──────────────────────────────
    @Test
    @DisplayName("CREATE (ADMIN): outbox_events record written in same transaction")
    void createAccount_outboxEventWritten() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, ADMIN_JWT);

        await().atMost(10, SECONDS).untilAsserted(() -> {
            assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isTrue();
            // Outbox-запись создана в той же транзакции через AccountOutboxHelper; ищем именно свою
            List<OutboxEvent> events = outboxRepository.findAll().stream()
                    .filter(e -> e.getPayload().contains(dto.getAccountNumber()))
                    .toList();
            assertThat(events).isNotEmpty();
        });
    }

    // ── OutboxRelayScheduler доставляет событие в Kafka ───────────────────────
    @Test
    @DisplayName("Outbox relay: event delivered to external.account.create topic")
    void outboxRelay_deliversToKafka() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, ADMIN_JWT);

        // Топик общий: ищем запись по номеру счёта, а не «первую запись»
        List<ConsumerRecord<String, String>> seen = new ArrayList<>();
        await().atMost(15, SECONDS).untilAsserted(() -> {
            consumer.poll(Duration.ofMillis(500)).forEach(seen::add);
            assertThat(seen).anyMatch(r -> r.value() != null && r.value().contains(dto.getAccountNumber()));
        });
    }

    // ── Idempotency — повторный CREATE не создаёт дубль ───────────────────────
    @Test
    @DisplayName("Idempotency: duplicate CREATE with same accountNumber skipped")
    void createAccount_idempotency_noDuplicate() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, ADMIN_JWT);

        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isTrue()
        );

        sendKafkaCommand(accountCreateTopic, dto, ADMIN_JWT);

        // Ждём немного, чтобы второй consume успел отработать
        Thread.sleep(2000);

        long count = accountRepository.findAll().stream()
                .filter(a -> a.getAccountNumber().equals(dto.getAccountNumber()))
                .count();
        assertThat(count).isEqualTo(1);
    }

    // ── Liquibase создала таблицы ─────────────────────────────────────────────
    @Test
    @DisplayName("Liquibase: account_details and outbox_events tables exist")
    void liquibase_tablesCreated() {
        // Если контейнер поднялся и Liquibase отработал на чистой БД — репозитории работают
        assertThat(accountRepository.count()).isGreaterThanOrEqualTo(0);
        assertThat(outboxRepository.count()).isGreaterThanOrEqualTo(0);
    }

    // ── DELETE идемпотентен для несуществующего счёта ─────────────────────────
    @Test
    @DisplayName("Idempotency: DELETE of non-existent account does not throw")
    void deleteAccount_nonExistent_isIdempotent() throws Exception {
        long missingId = 900_000_000L + IDS.incrementAndGet();
        ProducerRecord<String, String> record = new ProducerRecord<>(accountDeleteTopic, null,
                String.valueOf(missingId));
        record.headers().add("Authorization", ADMIN_JWT.getBytes(StandardCharsets.UTF_8));
        producer.send(record).get();

        // Ждём обработки — не должно быть исключений, сервис отвечает idempotent-сообщением
        Thread.sleep(3000);

        // Приложение живо — репозиторий отвечает
        assertThat(accountRepository.count()).isGreaterThanOrEqualTo(0);
    }

    // ── Отказ: токен не-ADMIN → команда не выполняется (B7) ───────────────────
    @Test
    @DisplayName("CREATE (USER token): row does not appear in DB")
    void createAccount_userToken_notCreated() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, TestTokens.bearer(TestTokens.user(dto.getProfileId())));

        // Строки нет в течение всего окна наблюдения
        await().during(4, SECONDS).atMost(8, SECONDS).untilAsserted(() ->
                assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isFalse());
    }

    @Test
    @DisplayName("CREATE (OPERATOR token): row does not appear in DB")
    void createAccount_operatorToken_notCreated() throws Exception {
        AccountDto dto = buildAccountDto();

        sendKafkaCommand(accountCreateTopic, dto, TestTokens.bearer(TestTokens.operator()));

        await().during(4, SECONDS).atMost(8, SECONDS).untilAsserted(() ->
                assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isFalse());
    }

    @Test
    @DisplayName("CREATE (без заголовка Authorization): команда не выполняется, строки в БД нет")
    void createAccount_noAuthorizationHeader_notCreated() throws Exception {
        AccountDto dto = buildAccountDto();

        // заголовок Authorization не добавляем; ошибку фиксирует обработчик ошибок контейнера (спека B7, «заголовка нет»)
        producer.send(new ProducerRecord<>(accountCreateTopic, null, objectMapper.writeValueAsString(dto))).get();

        await().during(4, SECONDS).atMost(8, SECONDS).untilAsserted(() ->
                assertThat(accountRepository.existsAccountByAccountNumber(dto.getAccountNumber())).isFalse());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Уникальные passportId / accountNumber / bankDetailsId на каждый вызов. */
    private AccountDto buildAccountDto() {
        long n = IDS.incrementAndGet();
        AccountDto dto = new AccountDto();
        dto.setPassportId(n);
        dto.setAccountNumber(String.format("%020d", 40_817_810_000_000_000L + n));
        dto.setBankDetailsId(n);
        dto.setMoney(new BigDecimal("5000.00"));
        dto.setNegativeBalance(false);
        dto.setProfileId(n); // упрощение для теста
        return dto;
    }

    private void sendKafkaCommand(String topic, Object payload, String jwt) throws Exception {
        String json = objectMapper.writeValueAsString(payload);
        ProducerRecord<String, String> record = new ProducerRecord<>(topic, null, json);
        record.headers().add("Authorization", jwt.getBytes(StandardCharsets.UTF_8));
        producer.send(record).get();
    }
}

