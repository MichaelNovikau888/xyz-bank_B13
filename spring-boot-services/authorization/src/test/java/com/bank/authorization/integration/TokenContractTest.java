package com.bank.authorization.integration;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Контракт токена (SPEC §3): токен, выданный authorization, проходит {@code JwtVerifier} из ядра
 * (настройки те же, что у {@code TestTokens.verifier()}) и содержит {@code authorities}, {@code profileId}
 * (для USER), {@code typ=access}, {@code iss}, {@code aud}, {@code jti}.
 */
@DisplayName("Контракт токена authorization (SPEC §3)")
class TokenContractTest extends AbstractIntegrationTest {

    private static final String PASSWORD = "Contract-pass-1@";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("Токен клиента проходит JwtVerifier ядра: sub, profileId, ROLE_USER, typ, iss, aud, jti")
    void userToken_passesCoreVerifierAndHasContractClaims() throws Exception {
        User user = saveUser(Role.USER.authority(), 4242L);

        String token = login(user.getEmail());

        BankPrincipal principal = TestTokens.verifier().verify(token);
        assertThat(principal.userId()).isEqualTo(String.valueOf(user.getId()));
        assertThat(principal.profileId()).isEqualTo(4242L);
        assertThat(principal.roles()).isEqualTo(Set.of(Role.USER));

        JsonNode claims = payload(token);
        assertThat(claims.get("authorities")).hasSize(1);
        assertThat(claims.get("authorities").get(0).asText()).isEqualTo("ROLE_USER");
        assertThat(claims.get("typ").asText()).isEqualTo("access");
        assertThat(claims.get("iss").asText()).isEqualTo(TestTokens.TEST_ISSUER);
        assertThat(claims.get("aud").asText()).isEqualTo(TestTokens.TEST_AUDIENCE);
        assertThat(claims.get("jti").asText()).isNotBlank();
        assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(60L * 60L);
    }

    @Test
    @DisplayName("Токен персонала: роль в authorities, claim profileId отсутствует")
    void staffTokens_haveNoProfileId() throws Exception {
        for (Role role : new Role[]{Role.OPERATOR, Role.ADMIN}) {
            User staff = saveUser(role.authority(), null);

            String token = login(staff.getEmail());

            BankPrincipal principal = TestTokens.verifier().verify(token);
            assertThat(principal.roles()).isEqualTo(Set.of(role));
            assertThat(principal.profileId()).isNull();
            assertThat(payload(token).has("profileId")).isFalse();
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private User saveUser(String role, Long profileId) {
        User user = new User();
        user.setEmail("contract-" + UUID.randomUUID() + "@example.test");
        user.setPassword(passwordEncoder.encode(PASSWORD));
        user.setRole(role);
        user.setProfileId(profileId);
        user.setStatus("ACTIVE");
        return userRepository.save(user);
    }

    private String login(String email) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of("email", email, "password", PASSWORD));
        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("accessToken").asText();
    }

    /** Payload JWT без проверки подписи — подпись и claims проверяет JwtVerifier выше. */
    private JsonNode payload(String token) throws Exception {
        String payloadPart = token.split("\\.")[1];
        byte[] json = Base64.getUrlDecoder().decode(payloadPart);
        return objectMapper.readTree(new String(json, StandardCharsets.UTF_8));
    }
}


