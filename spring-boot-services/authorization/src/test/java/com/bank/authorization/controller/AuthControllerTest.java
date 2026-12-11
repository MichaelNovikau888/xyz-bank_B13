package com.bank.authorization.controller;

import com.bank.authorization.entity.User;
import com.bank.authorization.integration.AbstractIntegrationTest;
import com.bank.authorization.outbox.OutboxEvent;
import com.bank.authorization.outbox.OutboxRepository;
import com.bank.authorization.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Интеграционный тест POST /api/v1/auth/register (B4).
 *
 * <p>Использует полный Spring-контекст (Testcontainers PostgreSQL + Kafka) через {@link AbstractIntegrationTest}.
 * MockMvc идёт через всю цепочку фильтров, без реального сетевого порта.
 *
 * <p>Покрываемые сценарии:
 * <ol>
 *   <li>Валидные данные → 201; в БД: ROLE_USER, PENDING_PROFILE, profile_id = null; событие в outbox</li>
 *   <li>Дублирующий email (в том числе в другом регистре) → 409</li>
 *   <li>Невалидный email → 400</li>
 *   <li>Слабый пароль (без спецсимвола) → 400</li>
 *   <li>Короткий пароль (&lt; 8 символов) → 400</li>
 *   <li>Роль и прочие служебные поля в запросе игнорируются: ROLE_ADMIN → ROLE_USER</li>
 *   <li>Два параллельных запроса с одним email → один 201 и один 409, но не 500</li>
 * </ol>
 *
 * <p>Тесты 1 и 2 переписаны в B4: раньше они закрепляли {@code requiresEmailVerification} в ответе.
 */
@AutoConfigureMockMvc
@DisplayName("AuthController — POST /api/v1/auth/register")
class AuthControllerTest extends AbstractIntegrationTest {

    private static final String REGISTER_URL = "/api/v1/auth/register";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @BeforeEach
    void cleanDb() {
        userRepository.deleteAll();
    }

    @AfterEach
    void cleanDbAfter() {
        userRepository.deleteAll();
    }

    private String body(String email) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "email",       email,
                "password",    "Strong1@pass",
                "fullName",    "Иван Иванов",
                "phoneNumber", "+79161234567"
        ));
    }

    // ── 1. Успешная регистрация ───────────────────────────────────────────────

    @Test
    @DisplayName("1. Валидные данные → 201; ROLE_USER, PENDING_PROFILE, profile_id = null; событие в outbox")
    void register_validRequest_returns201AndCreatesPendingUser() throws Exception {
        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ivan@example.com")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("ivan@example.com"))
                .andExpect(jsonPath("$.userId").isNumber())
                .andExpect(jsonPath("$.requiresEmailVerification").doesNotExist())
                .andExpect(jsonPath("$.message").value(
                        "Регистрация принята, профиль создаётся; войдите через несколько секунд."));

        User user = userRepository.findByEmail("ivan@example.com").orElseThrow();
        assertThat(user.getRole()).isEqualTo("ROLE_USER");
        assertThat(user.getStatus()).isEqualTo("PENDING_PROFILE");
        assertThat(user.getProfileId()).isNull();
        assertThat(user.getPassword()).isNotEqualTo("Strong1@pass").startsWith("$2");

        List<OutboxEvent> events = outboxRepository.findAll().stream()
                .filter(e -> "auth.user.registered".equals(e.getTopic())
                        && String.valueOf(user.getId()).equals(e.getPartitionKey()))
                .toList();
        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEventType()).isEqualTo("UserRegistered");
        assertThat(events.get(0).getPayload())
                .contains("\"userId\":" + user.getId())
                .contains("ivan@example.com")
                .doesNotContain("Strong1@pass")
                .doesNotContain(user.getPassword());
    }

    // ── 2. Дублирующий email → 409 ────────────────────────────────────────────

    @Test
    @DisplayName("2. Дублирующий email → 409 Conflict; ответ не обещает подтверждение email")
    void register_duplicateEmail_returns409() throws Exception {
        String body = body("dup@example.com");

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.email").value("dup@example.com"))
                .andExpect(jsonPath("$.requiresEmailVerification").doesNotExist());

        assertThat(userRepository.findAll()).hasSize(1);
    }

    @Test
    @DisplayName("2а. Тот же email в другом регистре → 409 (email нормализуется)")
    void register_sameEmailInOtherCase_returns409() throws Exception {
        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("case@example.com")))
                .andExpect(status().isCreated());

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("CASE@EXAMPLE.COM")))
                .andExpect(status().isConflict());

        assertThat(userRepository.findAll()).hasSize(1);
    }

    // ── 3. Невалидный email → 400 ─────────────────────────────────────────────

    @Test
    @DisplayName("3. Невалидный email → 400 Bad Request")
    void register_invalidEmail_returns400() throws Exception {
        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("not-an-email")))
                .andExpect(status().isBadRequest());
    }

    // ── 4. Пароль без спецсимвола → 400 ──────────────────────────────────────

    @Test
    @DisplayName("4. Пароль без спецсимвола → 400 Bad Request")
    void register_passwordWithoutSpecialChar_returns400() throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email",       "user@example.com",
                "password",    "NoSpecial1",   // нет @$!%*?&
                "fullName",    "Тест Тестов",
                "phoneNumber", "+79001234567"
        ));

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    // ── 5. Слишком короткий пароль → 400 ─────────────────────────────────────

    @Test
    @DisplayName("5. Пароль короче 8 символов → 400 Bad Request")
    void register_shortPassword_returns400() throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email",       "user2@example.com",
                "password",    "Ab1@",          // 4 символа — меньше минимума
                "fullName",    "Тест Тестов",
                "phoneNumber", "+79001234567"
        ));

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    // ── 6. Роль из запроса игнорируется ──────────────────────────────────────

    @Test
    @DisplayName("6. role=ROLE_ADMIN, status, profileId в запросе → 201, но создаётся ROLE_USER, PENDING_PROFILE, null")
    void register_roleInRequest_isIgnored() throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email",       "sneaky@example.com",
                "password",    "Strong1@pass",
                "fullName",    "Хитрый Клиент",
                "phoneNumber", "+79161234567",
                "role",        "ROLE_ADMIN",
                "status",      "ACTIVE",
                "profileId",   5
        ));

        mockMvc.perform(post(REGISTER_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated());

        User user = userRepository.findByEmail("sneaky@example.com").orElseThrow();
        assertThat(user.getRole()).isEqualTo("ROLE_USER");
        assertThat(user.getStatus()).isEqualTo("PENDING_PROFILE");
        assertThat(user.getProfileId()).isNull();
    }

    // ── 7. Гонка по email ────────────────────────────────────────────────────

    @Test
    @DisplayName("7. Два параллельных запроса с одним email → один 201 и один 409, не 500")
    void register_parallelSameEmail_oneCreatedOtherConflict() throws Exception {
        final String body = body("race@example.com");
        final int threads = 2;
        final CountDownLatch ready = new CountDownLatch(threads);
        final CountDownLatch go = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return mockMvc.perform(post(REGISTER_URL)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            Collections.sort(statuses);
            assertThat(statuses).containsExactly(201, 409);
        } finally {
            pool.shutdownNow();
        }

        assertThat(userRepository.findAll()).hasSize(1);
        User user = userRepository.findByEmail("race@example.com").orElseThrow();
        long events = outboxRepository.findAll().stream()
                .filter(e -> "auth.user.registered".equals(e.getTopic())
                        && String.valueOf(user.getId()).equals(e.getPartitionKey()))
                .count();
        assertThat(events).isEqualTo(1);
    }
}

