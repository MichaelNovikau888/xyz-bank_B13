package com.bank.authorization.integration;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.ProfileActivationService;
import com.bank.authorization.service.ProfileActivationService.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Активация клиента по {@code profile.created} (B4) на настоящем PostgreSQL и Kafka.
 *
 * <p>Пользователи создаются напрямую через репозиторий (уникальный email — UUID, уникальные profileId),
 * таблицу {@code users} тест не чистит: рядом работает outbox-реле и слушатели.
 * Условие активации и идемпотентность проверяются на реальном UPDATE, а не на заглушке репозитория.
 */
@DisplayName("profile.created — активация клиента")
class ProfileCreatedIntegrationTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "Correct-pass-1@";
    private static final String TOPIC = "profile.created";
    /** Уникальные id профилей: чужие тесты используют небольшие значения (55, 77, 777…). */
    private static final AtomicLong PROFILE_IDS = new AtomicLong(8_000_000L);

    @Autowired
    private ProfileActivationService activationService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    // ── helpers ───────────────────────────────────────────────────────────────

    private User saveUser(String status, Long profileId) {
        User user = new User();
        user.setEmail("pc-" + UUID.randomUUID() + "@example.test");
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setFullName("Тест Профиль");
        user.setPhoneNumber("+79161234567");
        user.setRole("ROLE_USER");
        user.setStatus(status);
        user.setProfileId(profileId);
        return userRepository.save(user);
    }

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private void publishProfileCreated(long userId, long profileId) throws Exception {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        String payload = objectMapper.writeValueAsString(Map.of(
                "userId", userId, "profileId", profileId, "createdAt", "2026-12-05T10:00:00"));
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(TOPIC, String.valueOf(userId), payload)).get(10, SECONDS);
            producer.flush();
        }
    }

    // ── условие активации (реальный UPDATE) ───────────────────────────────────

    @Test
    @DisplayName("Первая доставка: PENDING_PROFILE → ACTIVE, profile_id записан")
    void firstDelivery_activatesUser() {
        long profileId = PROFILE_IDS.incrementAndGet();
        User user = saveUser("PENDING_PROFILE", null);

        assertThat(activationService.activate(user.getId(), profileId)).isEqualTo(Result.ACTIVATED);

        User after = reload(user);
        assertThat(after.getStatus()).isEqualTo("ACTIVE");
        assertThat(after.getProfileId()).isEqualTo(profileId);
    }

    @Test
    @DisplayName("Повторная доставка того же события: результат тот же, ничего не меняется")
    void repeatedDelivery_changesNothing() {
        long profileId = PROFILE_IDS.incrementAndGet();
        User user = saveUser("PENDING_PROFILE", null);

        assertThat(activationService.activate(user.getId(), profileId)).isEqualTo(Result.ACTIVATED);
        assertThat(activationService.activate(user.getId(), profileId)).isEqualTo(Result.ALREADY_ACTIVE);
        assertThat(activationService.activate(user.getId(), profileId)).isEqualTo(Result.ALREADY_ACTIVE);

        User after = reload(user);
        assertThat(after.getStatus()).isEqualTo("ACTIVE");
        assertThat(after.getProfileId()).isEqualTo(profileId);
    }

    @Test
    @DisplayName("Событие с другим profileId для уже активированного клиента не перезаписывает профиль")
    void otherProfileId_doesNotOverwrite() {
        long profileId = PROFILE_IDS.incrementAndGet();
        long otherProfileId = PROFILE_IDS.incrementAndGet();
        User user = saveUser("PENDING_PROFILE", null);
        activationService.activate(user.getId(), profileId);

        assertThat(activationService.activate(user.getId(), otherProfileId)).isEqualTo(Result.NOT_APPLICABLE);

        assertThat(reload(user).getProfileId()).isEqualTo(profileId);
    }

    @Test
    @DisplayName("Неизвестный userId: пропуск без исключения")
    void unknownUser_isSkipped() {
        assertThat(activationService.activate(Integer.MAX_VALUE, PROFILE_IDS.incrementAndGet()))
                .isEqualTo(Result.UNKNOWN_USER);
    }

    @Test
    @DisplayName("Заблокированный пользователь не возвращается в ACTIVE повторной доставкой")
    void blockedUser_staysBlocked() {
        long profileId = PROFILE_IDS.incrementAndGet();
        User user = saveUser("PENDING_PROFILE", null);
        activationService.activate(user.getId(), profileId);
        User active = reload(user);
        active.setStatus("BLOCKED");
        userRepository.save(active);

        assertThat(activationService.activate(user.getId(), profileId)).isEqualTo(Result.NOT_APPLICABLE);

        assertThat(reload(user).getStatus()).isEqualTo("BLOCKED");
    }

    // ── сквозной сценарий: регистрация → profile.created → вход ───────────────

    @Test
    @DisplayName("Регистрация → вход 409 PROFILE_PENDING → событие profile.created из Kafka → вход 200 с profileId")
    void register_thenProfileCreated_thenLoginGivesToken() throws Exception {
        String email = "e2e-" + UUID.randomUUID() + "@example.test";
        long profileId = PROFILE_IDS.incrementAndGet();

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Strong1@pass",
                                "fullName", "Сквозной Клиент",
                                "phoneNumber", "+79161234567"))))
                .andExpect(status().isCreated());
        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.getStatus()).isEqualTo("PENDING_PROFILE");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Strong1@pass"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFILE_PENDING"));

        publishProfileCreated(user.getId(), profileId);

        await().atMost(30, SECONDS).untilAsserted(() -> {
            User after = reload(user);
            assertThat(after.getStatus()).isEqualTo("ACTIVE");
            assertThat(after.getProfileId()).isEqualTo(profileId);
        });

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", "Strong1@pass"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.profileId").value(profileId))
                .andExpect(jsonPath("$.user.roles[0]").value("ROLE_USER"));
    }

    @Test
    @DisplayName("Мусор в топике profile.created не ломает слушатель: следующее нормальное событие обрабатывается")
    void garbageInTopic_doesNotBlockNextEvent() throws Exception {
        long profileId = PROFILE_IDS.incrementAndGet();
        User user = saveUser("PENDING_PROFILE", null);

        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(props)) {
            producer.send(new ProducerRecord<>(TOPIC, "garbage", "это не JSON")).get(10, SECONDS);
            String unknownUser = "{\"userId\":2147483647,\"profileId\":1}";
            producer.send(new ProducerRecord<>(TOPIC, "unknown", unknownUser)).get(10, SECONDS);
            producer.flush();
        }
        publishProfileCreated(user.getId(), profileId);

        await().atMost(30, SECONDS).untilAsserted(() ->
                assertThat(reload(user).getStatus()).isEqualTo("ACTIVE"));
    }
}

