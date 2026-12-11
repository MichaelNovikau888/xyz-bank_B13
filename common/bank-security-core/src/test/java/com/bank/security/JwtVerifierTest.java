package com.bank.security;

import com.bank.security.testing.TestTokens;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtVerifierTest {

    private final JwtVerifier verifier = TestTokens.verifier();

    // ── валидные ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("валидный токен клиента → principal с profileId и ролью USER")
    void validUserToken() {
        BankPrincipal p = verifier.verify(TestTokens.user(42));

        assertThat(p.userId()).isEqualTo("user-42");
        assertThat(p.profileId()).isEqualTo(42L);
        assertThat(p.roles()).containsExactly(Role.USER);
        assertThat(p.isStaff()).isFalse();
    }

    @Test
    @DisplayName("токен персонала без profileId валиден")
    void validStaffTokens() {
        BankPrincipal op = verifier.verify(TestTokens.operator());
        BankPrincipal admin = verifier.verify(TestTokens.admin());

        assertThat(op.profileId()).isNull();
        assertThat(op.hasRole(Role.OPERATOR)).isTrue();
        assertThat(op.isStaff()).isTrue();
        assertThat(admin.hasRole(Role.ADMIN)).isTrue();
        assertThat(admin.isStaff()).isTrue();
    }

    @Test
    @DisplayName("принимает значение заголовка «Bearer …» в любом регистре схемы")
    void acceptsBearerHeader() {
        String token = TestTokens.admin();

        assertThat(verifier.verify(TestTokens.bearer(token)).hasRole(Role.ADMIN)).isTrue();
        assertThat(verifier.verify("bearer " + token).hasRole(Role.ADMIN)).isTrue();
        assertThat(verifier.verify("  BEARER   " + token + " ").hasRole(Role.ADMIN)).isTrue();
    }

    @Test
    @DisplayName("profileId в токене как int и как long читается одинаково")
    void profileIdAsInteger() {
        String token = RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.PROFILE_ID, 7));

        assertThat(verifier.verify(token).profileId()).isEqualTo(7L);
    }

    // ── отказы ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("нет токена: null / пусто / только «Bearer» → 401")
    void missingToken() {
        assertUnauthorized(null);
        assertUnauthorized("");
        assertUnauthorized("   ");
        assertUnauthorized("Bearer");
        assertUnauthorized("Bearer ");
    }

    @Test
    @DisplayName("мусор вместо токена → 401")
    void garbage() {
        assertUnauthorized("not-a-jwt");
        assertUnauthorized("Bearer a.b.c");
        assertUnauthorized("Basic dXNlcjpwYXNz");
    }

    @Test
    @DisplayName("просрочен → 401")
    void expired() {
        assertUnauthorized(TestTokens.expired(Role.USER));
        assertUnauthorized(TestTokens.expired(Role.ADMIN));
    }

    @Test
    @DisplayName("чужая подпись → 401")
    void foreignSignature() {
        assertUnauthorized(TestTokens.signedWithOtherSecret(Role.USER));
        assertUnauthorized(TestTokens.signedWithOtherSecret(Role.ADMIN));
    }

    @Test
    @DisplayName("подмена payload без пересчёта подписи → 401")
    void tamperedPayload() {
        String[] parts = TestTokens.user(1).split("\\.");
        String forgedPayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"user-1\",\"iss\":\"" + TestTokens.TEST_ISSUER + "\",\"aud\":\""
                        + TestTokens.TEST_AUDIENCE + "\",\"typ\":\"access\",\"authorities\":[\"ROLE_ADMIN\"],"
                        + "\"exp\":" + (System.currentTimeMillis() / 1000 + 600) + "}").getBytes());

        assertUnauthorized(parts[0] + "." + forgedPayload + "." + parts[2]);
    }

    @Test
    @DisplayName("не тот iss → 401")
    void wrongIssuer() {
        JwtSettings other = new JwtSettings(TestTokens.TEST_SECRET_BASE64, "someone-else", TestTokens.TEST_AUDIENCE);
        String token = new JwtIssuer(other).issue("user-1", 1L, List.of(Role.USER), Duration.ofMinutes(5));

        assertUnauthorized(token);
    }

    @Test
    @DisplayName("не тот aud → 401")
    void wrongAudience() {
        JwtSettings other = new JwtSettings(TestTokens.TEST_SECRET_BASE64, TestTokens.TEST_ISSUER, "other-audience");
        String token = new JwtIssuer(other).issue("user-1", 1L, List.of(Role.USER), Duration.ofMinutes(5));

        assertUnauthorized(token);
    }

    @Test
    @DisplayName("typ ≠ access (и typ отсутствует) → 401")
    void wrongType() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.TYPE, "refresh")));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.TYPE, null)));
    }

    @Test
    @DisplayName("нет authorities / пустой массив / не массив → 401")
    void badAuthorities() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.AUTHORITIES, null)));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.AUTHORITIES, List.of())));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.AUTHORITIES, "ROLE_USER")));
    }

    @Test
    @DisplayName("старый claim «roles» вместо «authorities» не принимается")
    void legacyRolesClaim() {
        String token = RawTokens.sign(RawTokens.validUserBuilder()
                .claim(TokenClaims.AUTHORITIES, null)
                .claim("roles", List.of("ROLE_ADMIN")));

        assertUnauthorized(token);
    }

    @Test
    @DisplayName("неизвестная роль среди authorities → 401")
    void unknownAuthority() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder()
                .claim(TokenClaims.AUTHORITIES, List.of("ROLE_USER", "ROLE_SUPERUSER"))));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder()
                .claim(TokenClaims.AUTHORITIES, List.of("USER"))));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder()
                .claim(TokenClaims.AUTHORITIES, List.of(1))));
    }

    @Test
    @DisplayName("ROLE_USER без profileId → 401")
    void userWithoutProfileId() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.PROFILE_ID, null)));
    }

    @Test
    @DisplayName("profileId не числом → 401")
    void profileIdNotNumber() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().claim(TokenClaims.PROFILE_ID, "7")));
    }

    @Test
    @DisplayName("нет sub → 401")
    void noSubject() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().setSubject(null)));
    }

    @Test
    @DisplayName("нет exp → 401 (токен без срока жизни не принимается)")
    void noExpiration() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder().setExpiration(null)));
    }

    @Test
    @DisplayName("алгоритм ≠ HS256 (HS384 тем же ключом) → 401")
    void otherAlgorithm() {
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder(), SignatureAlgorithm.HS384));
        assertUnauthorized(RawTokens.sign(RawTokens.validUserBuilder(), SignatureAlgorithm.HS512));
    }

    @Test
    @DisplayName("токен без подписи (alg=none) → 401")
    void unsignedToken() {
        String unsigned = RawTokens.validUserBuilder().compact();

        assertUnauthorized(unsigned);
    }

    @Test
    @DisplayName("в сообщении исключения нет ни токена, ни причины")
    void messageDoesNotLeak() {
        String token = TestTokens.expired(Role.ADMIN);

        assertThatThrownBy(() -> verifier.verify(token))
                .isInstanceOf(UnauthorizedException.class)
                .satisfies(e -> assertThat(e.getMessage())
                        .doesNotContain(token)
                        .doesNotContainIgnoringCase("expired at")
                        .doesNotContainIgnoringCase("signature"));
    }

    // ── настройки ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("слабый секрет (< 32 байт) → IllegalStateException при создании настроек")
    void weakSecret() {
        String weak = Base64.getEncoder().encodeToString(new byte[31]); // 31 байт

        assertThatThrownBy(() -> new JwtSettings(weak, "iss", "aud"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("too weak");
    }

    @Test
    @DisplayName("ровно 32 байта — принимается")
    void minimalSecretAccepted() {
        String ok = Base64.getEncoder().encodeToString(new byte[32]);

        assertThat(new JwtSettings(ok, "iss", "aud").issuer()).isEqualTo("iss");
    }

    @Test
    @DisplayName("секрет не задан / не Base64 → IllegalStateException")
    void missingOrInvalidSecret() {
        assertThatThrownBy(() -> new JwtSettings(null, "iss", "aud")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtSettings("  ", "iss", "aud")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtSettings("***not base64***", "iss", "aud"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("issuer и audience обязательны")
    void missingIssuerOrAudience() {
        assertThatThrownBy(() -> new JwtSettings(TestTokens.TEST_SECRET_BASE64, " ", "aud"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtSettings(TestTokens.TEST_SECRET_BASE64, "iss", null))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("секрет не попадает в toString и в сообщения об ошибках")
    void secretNotLeaked() {
        JwtSettings settings = TestTokens.TEST_SETTINGS;
        assertThat(settings.toString()).doesNotContain(TestTokens.TEST_SECRET_BASE64).contains("***");

        String weak = Base64.getEncoder().encodeToString(new byte[8]);
        assertThatThrownBy(() -> new JwtSettings(weak, "iss", "aud"))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(weak));
    }

    private void assertUnauthorized(String tokenOrHeader) {
        assertThatThrownBy(() -> verifier.verify(tokenOrHeader)).isInstanceOf(UnauthorizedException.class);
    }
}

