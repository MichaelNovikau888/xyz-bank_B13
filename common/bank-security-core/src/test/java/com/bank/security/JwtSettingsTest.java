package com.bank.security;

import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Fail-fast по секрету (SPEC B1, B0): понятное сообщение для каждой причины отказа. */
class JwtSettingsTest {

    private static final String ISSUER = "xyzbank-authorization";
    private static final String AUDIENCE = "xyzbank";

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "${JWT_SECRET_KEY}", "  ${JWT_SECRET_KEY}", "${JWT_SECRET_KEY:}"})
    void unsetSecret_saysNotConfigured(String secret) {
        assertThatThrownBy(() -> new JwtSettings(secret, ISSUER, AUDIENCE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT secret is not configured (set JWT_SECRET_KEY)");
    }

    @Test
    void notBase64_saysBase64() {
        assertThatThrownBy(() -> new JwtSettings("not base64 !!!", ISSUER, AUDIENCE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("JWT secret must be Base64-encoded");
    }

    @Test
    void tooShort_saysTooWeak() {
        assertThatThrownBy(() -> new JwtSettings("abc=", ISSUER, AUDIENCE))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("too weak");
    }

    @Test
    void errorMessages_neverContainTheSecretValue() {
        assertThatThrownBy(() -> new JwtSettings("${JWT_SECRET_KEY}", ISSUER, AUDIENCE))
                .hasMessageNotContaining("${");
    }

    @Test
    void validSecret_isAccepted() {
        JwtSettings settings = new JwtSettings(TestTokens.TEST_SECRET_BASE64, ISSUER, AUDIENCE);

        assertThat(settings.issuer()).isEqualTo(ISSUER);
        assertThat(settings.toString()).contains("secretBase64=***");
    }
}
