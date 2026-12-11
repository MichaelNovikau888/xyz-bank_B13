package com.bank.authorization.integration;

import com.bank.authorization.bootstrap.BootstrapAdminRunner;
import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP-вход authorization (B3): POST /api/v1/auth/login и GET /api/v1/auth/me.
 *
 * <p>У каждого теста свои email (UUID): лимит попыток хранится по email в общем Spring-контексте.
 * Токены в запросах к /me — только выданные самим сервисом либо {@link TestTokens}.
 */
@DisplayName("AuthController — login / me")
class AuthLoginIntegrationTest extends AbstractIntegrationTest {

    private static final String LOGIN_URL = "/api/v1/auth/login";
    private static final String ME_URL = "/api/v1/auth/me";
    private static final String PASSWORD = "Correct-pass-1@";
    private static final String WRONG_PASSWORD = "Wrong-pass-1@";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    // ── Успешный вход ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("Клиент: 200, Bearer-токен, expiresIn, user {id, profileId, email, roles}")
    void login_activeUser_returnsTokenAndUser() throws Exception {
        User user = saveUser("ROLE_USER", 777L, "ACTIVE");

        login(user.getEmail(), PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(3600))
                .andExpect(jsonPath("$.user.id").value(user.getId()))
                .andExpect(jsonPath("$.user.profileId").value(777))
                .andExpect(jsonPath("$.user.email").value(user.getEmail()))
                .andExpect(jsonPath("$.user.roles[0]").value("ROLE_USER"));
    }

    @Test
    @DisplayName("Оператор и администратор без профиля: 200, profileId = null")
    void login_staffWithoutProfile_returns200() throws Exception {
        for (String role : new String[]{"ROLE_OPERATOR", "ROLE_ADMIN"}) {
            User staff = saveUser(role, null, "ACTIVE");

            login(staff.getEmail(), PASSWORD)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.user.profileId").doesNotExist())
                    .andExpect(jsonPath("$.user.roles[0]").value(role));
        }
    }

    @Test
    @DisplayName("Email в другом регистре и с пробелами находит того же пользователя")
    void login_emailIsCaseInsensitive() throws Exception {
        User user = saveUser("ROLE_USER", 5L, "ACTIVE");

        login("  " + user.getEmail().toUpperCase() + " ", PASSWORD).andExpect(status().isOk());
    }

    // ── Бутстрап администратора ───────────────────────────────────────────────

    @Test
    @DisplayName("Bootstrap-админ создаётся из env один раз и логинится (200)")
    void bootstrapAdmin_isCreatedOnce_andCanLogin() throws Exception {
        userRepository.deleteAll(); // условие бутстрапа: в БД нет ни одного ADMIN
        String email = "Boot-" + UUID.randomUUID() + "@Example.test";
        String password = "Bootstrap-pass-1@";
        BootstrapAdminRunner runner = new BootstrapAdminRunner(userRepository, passwordEncoder, email, password);

        runner.run();
        runner.run(); // повторный старт — идемпотентно

        assertThat(userRepository.findAll()).hasSize(1);
        User admin = userRepository.findAll().get(0);
        assertThat(admin.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(admin.getStatus()).isEqualTo("ACTIVE");
        assertThat(admin.getProfileId()).isNull();
        assertThat(admin.getPassword()).isNotEqualTo(password).startsWith("$2");

        login(email, password)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.roles[0]").value("ROLE_ADMIN"));
    }

    // ── Неверные данные: один и тот же ответ ──────────────────────────────────

    @Test
    @DisplayName("Нет пользователя и неверный пароль → одинаковый 401 INVALID_CREDENTIALS")
    void login_unknownEmailAndWrongPassword_areIndistinguishable() throws Exception {
        User user = saveUser("ROLE_USER", 8L, "ACTIVE");

        String wrongPassword = login(user.getEmail(), WRONG_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();
        String unknownEmail = login("nobody-" + UUID.randomUUID() + "@example.test", PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(unknownEmail).get("message"))
                .isEqualTo(objectMapper.readTree(wrongPassword).get("message"));
    }

    @Test
    @DisplayName("Пустые email/пароль → 400")
    void login_blankFields_returns400() throws Exception {
        login("", "").andExpect(status().isBadRequest());
    }

    // ── Статусы ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("PENDING_PROFILE: верный пароль → 409 PROFILE_PENDING; неверный → 401 (статус не раскрывается)")
    void login_pendingProfile_returns409OnlyWithCorrectPassword() throws Exception {
        User user = saveUser("ROLE_USER", null, "PENDING_PROFILE");

        login(user.getEmail(), PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFILE_PENDING"));
        login(user.getEmail(), WRONG_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("BLOCKED: верный пароль → 403 ACCOUNT_BLOCKED; неверный → 401 (статус не раскрывается)")
    void login_blocked_returns403OnlyWithCorrectPassword() throws Exception {
        User user = saveUser("ROLE_USER", 9L, "BLOCKED");

        login(user.getEmail(), PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_BLOCKED"));
        login(user.getEmail(), WRONG_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    // ── Лимит попыток ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("6-я неудачная попытка подряд → 429, дальше даже верный пароль не пускает")
    void login_sixthFailedAttempt_returns429() throws Exception {
        User user = saveUser("ROLE_USER", 10L, "ACTIVE");

        for (int attempt = 1; attempt <= 5; attempt++) {
            login(user.getEmail(), WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }
        login(user.getEmail(), WRONG_PASSWORD)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("TOO_MANY_ATTEMPTS"));
        login(user.getEmail(), PASSWORD).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("Успешный вход сбрасывает счётчик неудач")
    void login_success_resetsFailureCounter() throws Exception {
        User user = saveUser("ROLE_USER", 11L, "ACTIVE");

        for (int attempt = 1; attempt <= 4; attempt++) {
            login(user.getEmail(), WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }
        login(user.getEmail(), PASSWORD).andExpect(status().isOk());
        for (int attempt = 1; attempt <= 5; attempt++) {
            login(user.getEmail(), WRONG_PASSWORD).andExpect(status().isUnauthorized());
        }
    }

    // ── GET /auth/me ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("/me без токена → 401")
    void me_withoutToken_returns401() throws Exception {
        mockMvc.perform(get(ME_URL)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("/me с просроченным токеном и с токеном, подписанным чужим секретом → 401")
    void me_withBadTokens_returns401() throws Exception {
        mockMvc.perform(get(ME_URL).header("Authorization", TestTokens.bearer(TestTokens.expired(Role.USER))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get(ME_URL).header("Authorization",
                        TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.USER))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("/me с токеном, выданным при входе → 200 и данные пользователя")
    void me_withLoginToken_returnsCurrentUser() throws Exception {
        User user = saveUser("ROLE_USER", 12L, "ACTIVE");
        String token = objectMapper.readTree(login(user.getEmail(), PASSWORD)
                        .andReturn().getResponse().getContentAsString())
                .get("accessToken").asText();

        mockMvc.perform(get(ME_URL).header("Authorization", TestTokens.bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId()))
                .andExpect(jsonPath("$.profileId").value(12))
                .andExpect(jsonPath("$.email").value(user.getEmail()))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_USER"));
    }

    @Test
    @DisplayName("/me с токеном не от этого сервиса (sub не id пользователя) → 401, не 500")
    void me_withForeignSubject_returns401() throws Exception {
        mockMvc.perform(get(ME_URL).header("Authorization", TestTokens.bearer(TestTokens.admin())))
                .andExpect(status().isUnauthorized());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private User saveUser(String role, Long profileId, String status) {
        User user = new User();
        user.setEmail("login-" + UUID.randomUUID() + "@example.test");
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setRole(role);
        user.setProfileId(profileId);
        user.setStatus(status);
        return userRepository.save(user);
    }

    private ResultActions login(String email, String password) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("email", email, "password", password));
        return mockMvc.perform(post(LOGIN_URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }
}


