package com.bank.authorization.integration;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Матрица доступа {@code /api/v1/admin/users} (B5): роль × метод. Образец — {@code PaymentAccessMatrixTest}.
 * Токены — только {@link TestTokens}; запросы идут через всю цепочку фильтров.
 *
 * <ul>
 *   <li>без токена, просроченный и с чужой подписью → 401;</li>
 *   <li>USER и OPERATOR → 403 и состояние не меняется;</li>
 *   <li>ADMIN → 201 на создании, 200 на остальных методах.</li>
 * </ul>
 */
@DisplayName("/api/v1/admin/users — матрица доступа")
class AdminUserAccessMatrixTest extends AbstractIntegrationTest {

    private static final String BASE = "/api/v1/admin/users";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    /** Один запрос матрицы: строится заново для каждой роли, чтобы у ADMIN была «своя» свежая цель. */
    private record Endpoint(String name, int okStatus, Supplier<MockHttpServletRequestBuilder> request) {
    }

    @Test
    @DisplayName("Без токена, просроченный и чужая подпись → 401 на всех методах")
    void withoutValidToken_401() throws Exception {
        for (Endpoint endpoint : endpoints()) {
            mockMvc.perform(endpoint.request().get())
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
            mockMvc.perform(endpoint.request().get()
                            .header("Authorization", TestTokens.bearer(TestTokens.expired(Role.ADMIN))))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(endpoint.request().get()
                            .header("Authorization", TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.ADMIN))))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    @DisplayName("USER и OPERATOR → 403 на всех методах; пользователь не создан и не изменён")
    void userAndOperator_403_andNothingChanges() throws Exception {
        for (String token : new String[]{TestTokens.user(5), TestTokens.operator()}) {
            String email = "matrix-" + UUID.randomUUID() + "@example.test";
            User target = saveStaff("ROLE_OPERATOR");

            for (Endpoint endpoint : endpoints(email, target, target)) {
                mockMvc.perform(endpoint.request().get().header("Authorization", TestTokens.bearer(token)))
                        .andExpect(status().isForbidden())
                        .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
            }

            assertThat(userRepository.existsByEmail(email)).isFalse();
            User after = userRepository.findById(target.getId()).orElseThrow();
            assertThat(after.getRole()).isEqualTo("ROLE_OPERATOR");
            assertThat(after.getStatus()).isEqualTo("ACTIVE");
        }
    }

    @Test
    @DisplayName("ADMIN → 201 на создании и 200 на остальных методах")
    void admin_200() throws Exception {
        String email = "matrix-" + UUID.randomUUID() + "@example.test";
        // Две разные цели: роль первой станет ADMIN, вторую блокируем — блокировка единственного ADMIN дала бы 409.
        User roleTarget = saveStaff("ROLE_OPERATOR");
        User statusTarget = saveStaff("ROLE_OPERATOR");

        for (Endpoint endpoint : endpoints(email, roleTarget, statusTarget)) {
            mockMvc.perform(endpoint.request().get()
                            .header("Authorization", TestTokens.bearer(TestTokens.admin())))
                    .andExpect(status().is(endpoint.okStatus()));
        }
        assertThat(userRepository.existsByEmail(email)).isTrue();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Endpoint[] endpoints() {
        User target = saveStaff("ROLE_OPERATOR");
        return endpoints("matrix-" + UUID.randomUUID() + "@example.test", target, target);
    }

    private Endpoint[] endpoints(String email, User roleTarget, User statusTarget) {
        String createBody = "{\"email\":\"" + email + "\",\"password\":\"Strong-pass-1@\","
                + "\"fullName\":\"Matrix Staff\",\"role\":\"OPERATOR\"}";
        return new Endpoint[]{
                new Endpoint("POST " + BASE, 201, () -> post(BASE)
                        .contentType(MediaType.APPLICATION_JSON).content(createBody)),
                new Endpoint("GET " + BASE, 200, () -> get(BASE)),
                new Endpoint("PATCH role", 200, () -> patch(BASE + "/" + roleTarget.getId() + "/role")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}")),
                new Endpoint("PATCH status", 200, () -> patch(BASE + "/" + statusTarget.getId() + "/status")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"BLOCKED\"}")),
        };
    }

    private User saveStaff(String role) {
        User user = new User();
        user.setEmail("matrix-target-" + UUID.randomUUID() + "@example.test");
        user.setPassword(passwordEncoder.encode("Correct-pass-1@"));
        user.setRole(role);
        user.setStatus("ACTIVE");
        return userRepository.save(user);
    }
}

