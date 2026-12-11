package com.bank.security;

import com.bank.security.testing.TestTokens;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtIssuerTest {

    private final JwtIssuer issuer = new JwtIssuer(TestTokens.TEST_SETTINGS);
    private final JwtVerifier verifier = new JwtVerifier(TestTokens.TEST_SETTINGS);

    private Jws<Claims> parse(String token) {
        byte[] key = Base64.getDecoder().decode(TestTokens.TEST_SECRET_BASE64);
        return Jwts.parserBuilder().setSigningKey(Keys.hmacShaKeyFor(key)).build().parseClaimsJws(token);
    }

    @Test
    @DisplayName("round-trip: что выпустили, то и проверили")
    void roundTrip() {
        String token = issuer.issue("123", 55L, List.of(Role.USER), Duration.ofMinutes(60));

        BankPrincipal p = verifier.verify(token);

        assertThat(p.userId()).isEqualTo("123");
        assertThat(p.profileId()).isEqualTo(55L);
        assertThat(p.roles()).containsExactly(Role.USER);
    }

    @Test
    @DisplayName("round-trip для staff и для нескольких ролей")
    void roundTripStaffAndMultipleRoles() {
        BankPrincipal admin = verifier.verify(issuer.issue("1", null, List.of(Role.ADMIN), Duration.ofMinutes(5)));
        BankPrincipal both = verifier.verify(
                issuer.issue("2", 9L, List.of(Role.USER, Role.OPERATOR), Duration.ofMinutes(5)));

        assertThat(admin.roles()).containsExactly(Role.ADMIN);
        assertThat(both.roles()).containsExactlyInAnyOrder(Role.USER, Role.OPERATOR);
        assertThat(both.profileId()).isEqualTo(9L);
    }

    @Test
    @DisplayName("claims соответствуют контракту §3")
    void claimsMatchContract() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
        String token = new JwtIssuer(TestTokens.TEST_SETTINGS, clock)
                .issue("123", 55L, List.of(Role.USER), Duration.ofMinutes(60));
        // токен «из прошлого» — проверяем его claims парсером с теми же часами
        Claims claims = Jwts.parserBuilder()
                .setSigningKey(Keys.hmacShaKeyFor(Base64.getDecoder().decode(TestTokens.TEST_SECRET_BASE64)))
                .setClock(() -> java.util.Date.from(Instant.parse("2026-12-01T10:30:00Z")))
                .build().parseClaimsJws(token).getBody();

        assertThat(claims.getSubject()).isEqualTo("123");
        assertThat(claims.getIssuer()).isEqualTo(TestTokens.TEST_ISSUER);
        assertThat(claims.getAudience()).isEqualTo(TestTokens.TEST_AUDIENCE);
        assertThat(claims.get(TokenClaims.TYPE)).isEqualTo("access");
        assertThat(claims.get(TokenClaims.AUTHORITIES)).isEqualTo(List.of("ROLE_USER"));
        assertThat(((Number) claims.get(TokenClaims.PROFILE_ID)).longValue()).isEqualTo(55L);
        assertThat(claims.getId()).isNotBlank();
        assertThat(claims.getIssuedAt().toInstant()).isEqualTo(Instant.parse("2026-12-01T10:00:00Z"));
        assertThat(claims.getExpiration().toInstant()).isEqualTo(Instant.parse("2026-12-01T11:00:00Z"));
    }

    @Test
    @DisplayName("алгоритм всегда HS256, даже при секрете из 48 байт (иначе jjwt выбрал бы HS384)")
    void algorithmIsHs256() {
        assertThat(Base64.getDecoder().decode(TestTokens.TEST_SECRET_BASE64)).hasSize(48);

        String token = issuer.issue("1", 1L, List.of(Role.USER), Duration.ofMinutes(1));

        assertThat(parse(token).getHeader().getAlgorithm()).isEqualTo("HS256");
    }

    @Test
    @DisplayName("у staff claim profileId отсутствует")
    void staffHasNoProfileIdClaim() {
        String token = issuer.issue("1", null, List.of(Role.OPERATOR), Duration.ofMinutes(1));

        assertThat(parse(token).getBody()).doesNotContainKey(TokenClaims.PROFILE_ID);
    }

    @Test
    @DisplayName("jti уникален")
    void jtiIsUnique() {
        String a = issuer.issue("1", 1L, List.of(Role.USER), Duration.ofMinutes(1));
        String b = issuer.issue("1", 1L, List.of(Role.USER), Duration.ofMinutes(1));

        assertThat(parse(a).getBody().getId()).isNotEqualTo(parse(b).getBody().getId());
    }

    @Test
    @DisplayName("нарушение контракта при выпуске → IllegalArgumentException")
    void invalidArguments() {
        Duration ttl = Duration.ofMinutes(1);
        assertThatThrownBy(() -> issuer.issue("1", null, List.of(Role.USER), ttl))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue("1", 1L, List.of(), ttl))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue("1", 1L, null, ttl))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue(" ", 1L, List.of(Role.USER), ttl))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue("1", 1L, Set.of(Role.USER), Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> issuer.issue("1", 1L, Set.of(Role.USER), Duration.ofMinutes(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

