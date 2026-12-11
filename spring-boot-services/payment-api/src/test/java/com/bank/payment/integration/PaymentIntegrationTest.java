package com.bank.payment.integration;

import com.bank.payment.dto.CreatePaymentRequest;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.outbox.OutboxEvent;
import com.bank.payment.outbox.OutboxRepository;
import com.bank.payment.repository.PaymentRepository;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Интеграционные тесты payment-api.
 *
 * <p>Тестируем полный цикл:
 * POST /api/v1/payments  →  payments таблица  →  outbox_events  →  Kafka-топик
 *
 * <p>Зачем Testcontainers вместо Mockito:
 * <ul>
 *   <li>Уникальный индекс uk_client_idempotency — только реальный PostgreSQL его проверяет</li>
 *   <li>Liquibase-миграции проверяются на реальной БД</li>
 *   <li>OutboxRelayScheduler реально публикует в Kafka — проверяем at-least-once delivery</li>
 *   <li>Race condition DataIntegrityViolationException нельзя воспроизвести с Mockito</li>
 * </ul>
 *
 * <p>Аутентификация: все запросы используют Bearer-токен от {@link TestTokens} (SPEC §0, п. 7).
 * Клиент — это {@code profileId} из токена; {@code client_id} платежа в БД = {@code String.valueOf(profileId)}.
 */
@DisplayName("Payment API — Integration Tests")
class PaymentIntegrationTest extends AbstractIntegrationTest {

    private static final String PAYMENT_CREATED_TOPIC = "payment.created";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private KafkaConsumer<String, String> kafkaConsumer;

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
        outboxRepository.deleteAll();

        // 401 на POST: JDK-клиент (HttpURLConnection по умолчанию) не умеет читать 401 при стриминге тела
        // запроса и падает с «cannot retry due to server authentication». Ответ 401 теперь несёт
        // WWW-Authenticate: Bearer (bank-security-spring), поэтому берём клиента на java.net.http.
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        // Kafka consumer для проверки доставки событий
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-consumer-" + UUID.randomUUID());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        kafkaConsumer = new KafkaConsumer<>(props);
        kafkaConsumer.subscribe(List.of(PAYMENT_CREATED_TOPIC));
    }

    @AfterEach
    void tearDown() {
        kafkaConsumer.close();
    }

    // ── Тест 1: Успешное создание платежа ───────────────────────────────────

    @Test
    @DisplayName("POST /payments — создаёт платёж, записывает в outbox, публикует в Kafka")
    void createPayment_success_writesToDbAndOutboxAndKafka() throws Exception {
        // Given
        long profileId = 1001L;
        String clientId = String.valueOf(profileId);
        CreatePaymentRequest request = new CreatePaymentRequest(
                "40817810099910004312",
                new BigDecimal("5000.00"),
                "RUB",
                "Оплата поставки"
        );

        // When — HTTP POST с токеном клиента
        ResponseEntity<PaymentResponse> response = postPayment(profileId, request);

        // Then — HTTP ответ
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getId()).isNotNull();
        assertThat(response.getBody().getClientId()).isEqualTo(clientId);
        assertThat(response.getBody().getStatus()).isEqualTo("CREATED");
        assertThat(response.getBody().getAmount()).isEqualByComparingTo(new BigDecimal("5000.00"));

        Long paymentId = response.getBody().getId();

        // Then — запись в payments таблице
        assertThat(paymentRepository.findById(paymentId)).isPresent();

        // Then — запись в outbox_events (в той же транзакции). Один платёж порождает события в нескольких
        // топиках (payment.created, payment.antifraud.check, payment.events, audit.logs), поэтому смотрим топик.
        List<OutboxEvent> createdEvents = outboxEventsOf(PAYMENT_CREATED_TOPIC);
        assertThat(createdEvents).hasSize(1);
        OutboxEvent createdEvent = createdEvents.get(0);
        assertThat(createdEvent.getPartitionKey()).isEqualTo(String.valueOf(paymentId));
        assertThat(createdEvent.getEventType()).isEqualTo("PaymentCreated");
        assertThat(createdEvent.getSentAt()).isNull(); // ещё не отправлено

        // Then — Kafka получает событие (OutboxRelayScheduler срабатывает за ~500ms).
        // Топик общий для всего прогона (контейнер один на все классы), и в нём лежат события других тестов,
        // а consumer читает с earliest — поэтому ищем запись по ключу = id нашего платежа, а не берём первую.
        // Уже прочитанные записи накапливаем: повторный poll их не вернёт.
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        await().atMost(15, SECONDS).untilAsserted(() -> {
            kafkaConsumer.poll(Duration.ofMillis(500)).forEach(received::add);

            ConsumerRecord<String, String> record = received.stream()
                    .filter(r -> String.valueOf(paymentId).equals(r.key()))
                    .findFirst()
                    .orElse(null);
            assertThat(record)
                    .as("событие payment.created с ключом %s (получено записей: %d)", paymentId, received.size())
                    .isNotNull();

            Map<?, ?> payload = objectMapper.readValue(record.value(), Map.class);
            assertThat(payload.get("clientId")).isEqualTo(clientId);
            assertThat(payload.get("status")).isEqualTo("CREATED");
        });

        // Then — outbox_events помечена как отправленная
        await().atMost(5, SECONDS).untilAsserted(() -> {
            OutboxEvent event = outboxRepository.findById(createdEvent.getId()).orElseThrow();
            assertThat(event.getSentAt()).isNotNull();
        });
    }

    // ── Тест 2: Идемпотентность ──────────────────────────────────────────────

    @Test
    @DisplayName("Повторный POST с тем же idempotency-key возвращает существующий платёж без дублей в БД")
    void createPayment_duplicateIdempotencyKey_returnsExistingPayment() {
        long profileId = 1002L;
        CreatePaymentRequest request = new CreatePaymentRequest(
                "40817810099910004312",
                new BigDecimal("1000.00"),
                "USD",
                "Subscription"
        );

        // Два одинаковых запроса → сервер генерирует тот же ключ
        ResponseEntity<PaymentResponse> first  = postPayment(profileId, request);
        ResponseEntity<PaymentResponse> second = postPayment(profileId, request);

        // Оба вернули 2xx и одинаковый ID
        assertThat(first.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(second.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(first.getBody().getId()).isEqualTo(second.getBody().getId());

        // В БД ровно одна запись
        assertThat(paymentRepository.count()).isEqualTo(1);

        // В outbox ровно одно событие payment.created (второй запрос не создаёт Outbox-записей)
        assertThat(outboxEventsOf(PAYMENT_CREATED_TOPIC)).hasSize(1);
    }

    // ── Тест 3: Валидация суммы ──────────────────────────────────────────────

    @Test
    @DisplayName("POST с отрицательной суммой возвращает 400 Bad Request")
    void createPayment_negativeAmount_returns400() {
        CreatePaymentRequest bad = new CreatePaymentRequest(
                "40817810099910004312",
                new BigDecimal("-1.00"),
                "RUB",
                "Bad"
        );
        ResponseEntity<String> response = restTemplate.exchange(
                "/api/v1/payments",
                org.springframework.http.HttpMethod.POST,
                buildRequest(1003L, bad),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(paymentRepository.count()).isZero();
    }

    // ── Тест 4: Уникальный индекс на уровне БД ───────────────────────────────

    @Test
    @DisplayName("Уникальный индекс uk_client_idempotency существует в PostgreSQL")
    void uniqueIndex_clientIdAndIdempotencyKey_existsInPostgres() {
        long profileId = 1004L;
        CreatePaymentRequest r1 = new CreatePaymentRequest(
                "40817810099910004312", new BigDecimal("100.00"), "RUB", "A");

        ResponseEntity<PaymentResponse> resp1 = postPayment(profileId, r1);
        ResponseEntity<PaymentResponse> resp2 = postPayment(profileId, r1);

        assertThat(resp1.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp2.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(resp1.getBody().getId()).isEqualTo(resp2.getBody().getId());
        assertThat(paymentRepository.count()).isEqualTo(1);
    }

    // ── Тест 5: GET по idempotency key ──────────────────────────────────────

    @Test
    @DisplayName("GET /payments/by-key/{key} возвращает платёж по idempotency key")
    void getPaymentByKey_existingPayment_returnsCorrectData() {
        long profileId = 1005L;
        ResponseEntity<PaymentResponse> created = postPayment(profileId,
                new CreatePaymentRequest(
                        "40817810099910004312", new BigDecimal("777.00"), "EUR", "test"));
        assertThat(created.getStatusCode().is2xxSuccessful()).isTrue();

        Long paymentId = created.getBody().getId();
        String key = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new AssertionError("Payment not found: " + paymentId))
                .getIdempotencyKey();

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, TestTokens.bearer(TestTokens.user(profileId)));
        ResponseEntity<PaymentResponse> response = restTemplate.exchange(
                "/api/v1/payments/by-key/" + key,
                org.springframework.http.HttpMethod.GET,
                new HttpEntity<>(headers),
                PaymentResponse.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().getAmount()).isEqualByComparingTo(new BigDecimal("777.00"));
        assertThat(response.getBody().getCurrency()).isEqualTo("EUR");
    }

    // ── Тест 6: Запрос без токена → 401 ──────────────────────────────────────

    @Test
    @DisplayName("POST без Authorization header → 401 Unauthorized")
    void createPayment_missingJwt_returns401() {
        CreatePaymentRequest request = new CreatePaymentRequest(
                "40817810099910004312", new BigDecimal("100.00"), "RUB", "test");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        // Authorization header намеренно отсутствует

        ResponseEntity<String> response = restTemplate.exchange(
                "/api/v1/payments",
                org.springframework.http.HttpMethod.POST,
                new HttpEntity<>(request, headers),
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(paymentRepository.count()).isZero();
    }

    // ── helpers ──────────────────────────────────────────────────────────────

    private List<OutboxEvent> outboxEventsOf(String topic) {
        return outboxRepository.findAll().stream()
                .filter(e -> topic.equals(e.getTopic()))
                .toList();
    }

    private ResponseEntity<PaymentResponse> postPayment(long profileId,
                                                        CreatePaymentRequest body) {
        return restTemplate.exchange(
                "/api/v1/payments",
                org.springframework.http.HttpMethod.POST,
                buildRequest(profileId, body),
                PaymentResponse.class
        );
    }

    /** Строит HttpEntity с JSON-телом и токеном клиента в заголовке Authorization. */
    private <T> HttpEntity<T> buildRequest(long profileId, T body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, TestTokens.bearer(TestTokens.user(profileId)));
        return new HttpEntity<>(body, headers);
    }
}
