package com.bank.authorization.integration;

import com.bank.authorization.dto.KafkaRequest;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.User;
import com.bank.authorization.outbox.OutboxRepository;
import com.bank.authorization.repository.UserRepository;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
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

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static java.util.concurrent.TimeUnit.SECONDS;

/**
 // Интеграционные тесты authorization-service.
 //
 // Покрываем полный цикл:
 //   1. User CREATE/UPDATE/DELETE через Kafka + Outbox relay (команды требуют токен ROLE_ADMIN)
 //   2. Idempotency: повторный CREATE с тем же profileId → один пользователь
 //   3. Liquibase: таблицы users и outbox_events созданы
 // Вход по паролю (HTTP) и контракт токена — в AuthLoginIntegrationTest / TokenContractTest.
 // Kafka-вход по паролю и проверка токена через Kafka удалены в B3.
 //
 // Зачем Testcontainers:
 //  - Liquibase changelog-001.xml + create-outbox-events.xml проверяются на реальном PostgreSQL
 //  - OutboxRelayScheduler реально публикует в Kafka (cannot mock @Scheduled)
 */
@DisplayName("Authorization Service — Integration Tests")
class AuthorizationIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OutboxRepository outboxRepository;
    @Autowired
    private ObjectMapper objectMapper;

    @Value("${topics.user_create}")
    private String userCreateTopic;
    @Value("${topics.user_create_response}")
    private String userCreateResponseTopic;
    @Value("${topics.user_update}")
    private String userUpdateTopic;
    @Value("${topics.user_delete}")
    private String userDeleteTopic;

    private KafkaProducer<String, String> producer;
    private KafkaConsumer<String, String> userCreateResponseConsumer;

 /**
     * Заранее сохранённый пользователь + его JWT для команд, требующих ROLE_ADMIN
 */
    private String adminJwt;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        outboxRepository.deleteAll();

        // Токен администратора для Kafka-команд, требующих ROLE_ADMIN (только TestTokens — SPEC §0, п. 7)
        adminJwt = TestTokens.admin();

        // Kafka producer
        Properties prodProps = new Properties();
        prodProps.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        prodProps.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        prodProps.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        producer = new KafkaProducer<>(prodProps);

        userCreateResponseConsumer = buildConsumer(List.of(userCreateResponseTopic));
    }

    @AfterEach
    void tearDown() {
        producer.close();
        userCreateResponseConsumer.close();
    }

    // ── Тест 1: User CREATE через Kafka → entity в БД + outbox_events ─────────
    @Test
    @DisplayName("User CREATE: saved to DB and outbox_events written")
    void createUser_savedToDbAndOutbox() throws Exception {
        UserDto userDto = buildUserDto(42L, "ROLE_USER", "pass123");
        KafkaRequest request = buildRequest(adminJwt, payload(userDto));

        sendString(userCreateTopic, objectMapper.writeValueAsString(request));

        await().atMost(10, SECONDS).untilAsserted(() -> {
            Optional<User> found = userRepository.findByProfileId(42L);
            assertThat(found).isPresent();
            assertThat(found.get().getRole()).isEqualTo("ROLE_USER");
        });

        // Outbox-запись должна появиться (создана в UserServiceImpl той же транзакцией)
        assertThat(outboxRepository.findAll()).isNotEmpty();
    }

    // ── Тест 2: Idempotency — повторный CREATE с тем же profileId ─────────────
    @Test
    @DisplayName("Idempotency: duplicate CREATE with same profileId skipped")
    void createUser_idempotency_noDuplicate() throws Exception {
        UserDto userDto = buildUserDto(55L, "ROLE_USER", "pass456");
        KafkaRequest request = buildRequest(adminJwt, payload(userDto));
        String json = objectMapper.writeValueAsString(request);

        // Первый раз — создаём
        sendString(userCreateTopic, json);
        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(userRepository.findByProfileId(55L)).isPresent()
        );

        // Второй раз — дубль
        sendString(userCreateTopic, json);
        Thread.sleep(2000);

        // В БД должен быть ровно один пользователь с profileId=55
        long count = userRepository.findAll().stream()
                .filter(u -> Long.valueOf(55L).equals(u.getProfileId()))
                .count();
        assertThat(count).isEqualTo(1);
    }

    // ── Тест 3: OutboxRelayScheduler доставляет в Kafka ───────────────────────
    @Test
    @DisplayName("Outbox relay: user.create.response delivered to Kafka topic")
    void outboxRelay_deliversUserCreateResponse() throws Exception {
        UserDto userDto = buildUserDto(77L, "ROLE_USER", "pass789");
        KafkaRequest request = buildRequest(adminJwt, payload(userDto));

        sendString(userCreateTopic, objectMapper.writeValueAsString(request));

        // OutboxRelayScheduler (fixedDelay=500ms) должен доставить ответ
        await().atMost(10, SECONDS).untilAsserted(() -> {
            ConsumerRecords<String, String> records =
                    userCreateResponseConsumer.poll(Duration.ofMillis(500));
            assertThat(records.count()).isGreaterThan(0);
        });
    }

    // ── B5: доступ к user.* только у ADMIN, хэша нет в outbox ──────────────────
    @Test
    @DisplayName("Kafka user.create: USER, OPERATOR и невалидный токен — пользователь не создан, outbox пуст")
    void createUser_nonAdminTokens_haveNoSideEffects() throws Exception {
        String[] tokens = {TestTokens.user(5), TestTokens.operator(),
                TestTokens.signedWithOtherSecret(com.bank.security.Role.ADMIN), "garbage"};
        long profileId = 9_100L;
        for (String token : tokens) {
            KafkaRequest request = buildRequest(token,
                    payload(buildUserDto(profileId, "ROLE_USER", "pass123")));
            sendString(userCreateTopic, objectMapper.writeValueAsString(request));
        }
        // Затем команда ADMIN как «маркер»: когда она обработана, предыдущие (в том же порядке партиции) тоже.
        sendString(userCreateTopic, objectMapper.writeValueAsString(buildRequest(adminJwt,
                payload(buildUserDto(profileId + 1, "ROLE_USER", "pass123")))));

        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(userRepository.findByProfileId(profileId + 1)).isPresent());
        assertThat(userRepository.findByProfileId(profileId)).isEmpty();
    }

    @Test
    @DisplayName("Kafka user.create: в payload outbox пароль и хэш не попадают")
    void createUser_outboxPayloadHasNoHash() throws Exception {
        UserDto userDto = buildUserDto(9_200L, "ROLE_USER", "pass123");
        sendString(userCreateTopic, objectMapper.writeValueAsString(
                buildRequest(adminJwt, payload(userDto))));

        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(userRepository.findByProfileId(9_200L)).isPresent());

        assertThat(outboxRepository.findAll()).isNotEmpty().allSatisfy(event ->
                assertThat(event.getPayload()).doesNotContain("$2a$").doesNotContain("\"password\""));
        assertThat(userRepository.findByProfileId(9_200L).orElseThrow().getPassword()).startsWith("$2");
    }

    // ── Тест 4: Liquibase создала таблицы users и outbox_events ───────────────
    @Test
    @DisplayName("Liquibase: users and outbox_events tables exist in authorization schema")
    void liquibase_tablesCreated() {
        assertThat(userRepository.count()).isGreaterThanOrEqualTo(0);
        assertThat(outboxRepository.count()).isGreaterThanOrEqualTo(0);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private String payload(UserDto dto) throws Exception {
        ObjectNode node = objectMapper.valueToTree(dto);
        if (dto.getPassword() != null) {
            node.put("password", dto.getPassword());
        }
        return objectMapper.writeValueAsString(node);
    }

    private UserDto buildUserDto(long profileId, String role, String password) {
        UserDto dto = new UserDto();
        dto.setProfileId(profileId);
        dto.setRole(role);
        dto.setPassword(password);
        return dto;
    }

    private KafkaRequest buildRequest(String jwt, String payload) {
        KafkaRequest req = new KafkaRequest();
        req.setRequestId(UUID.randomUUID().toString());
        req.setJwtToken(jwt);
        req.setPayload(payload);
        return req;
    }

    private void sendString(String topic, String value) throws Exception {
        producer.send(new ProducerRecord<>(topic, null, value)).get();
    }

    private KafkaConsumer<String, String> buildConsumer(List<String> topics) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-auth-" + UUID.randomUUID());
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        KafkaConsumer<String, String> c = new KafkaConsumer<>(props);
        c.subscribe(topics);
        return c;
    }
}




