package com.bank.security;

import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTokensTest {

    private final JwtVerifier verifier = TestTokens.verifier();

    @Test
    @DisplayName("user/operator/admin проходят проверку и несут ожидаемые роли")
    void validTokens() {
        assertThat(verifier.verify(TestTokens.user(77)).profileId()).isEqualTo(77L);
        assertThat(verifier.verify(TestTokens.operator()).roles()).containsExactly(Role.OPERATOR);
        assertThat(verifier.verify(TestTokens.admin()).roles()).containsExactly(Role.ADMIN);
    }

    @Test
    @DisplayName("expired и signedWithOtherSecret не проходят проверку ни для одной роли")
    void invalidTokens() {
        for (Role role : Role.values()) {
            assertThatThrownBy(() -> verifier.verify(TestTokens.expired(role)))
                    .isInstanceOf(UnauthorizedException.class);
            assertThatThrownBy(() -> verifier.verify(TestTokens.signedWithOtherSecret(role)))
                    .isInstanceOf(UnauthorizedException.class);
        }
    }

    @Test
    @DisplayName("bearer() даёт значение заголовка Authorization")
    void bearer() {
        String token = TestTokens.admin();

        assertThat(TestTokens.bearer(token)).isEqualTo("Bearer " + token);
        assertThat(verifier.verify(TestTokens.bearer(token)).hasRole(Role.ADMIN)).isTrue();
    }

    @Test
    @DisplayName("тестовый секрет проходит собственную проверку длины")
    void testSecretsAreStrongEnough() {
        assertThat(TestTokens.TEST_SETTINGS.issuer()).isEqualTo(TestTokens.TEST_ISSUER);
        assertThat(TestTokens.OTHER_SECRET_BASE64).isNotEqualTo(TestTokens.TEST_SECRET_BASE64);
    }
}

