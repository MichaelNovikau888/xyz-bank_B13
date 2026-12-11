package com.bank.security.quarkus;

import com.bank.security.AccessDeniedException;
import com.bank.security.UnauthorizedException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Тело и заголовки по SPEC §4.2. Требует реализацию {@code RuntimeDelegate} в test-classpath (см. pom). */
class BankSecurityExceptionMapperTest {

    private static final String SECRET_DETAIL = "eyJhbGciOiJIUzI1NiJ9.secret-token-fragment";

    @Test
    void unauthorized_is401_withBearerChallengeAndSpecBody() {
        Response response = new BankSecurityExceptionMapper.Unauthorized()
                .toResponse(new UnauthorizedException(SECRET_DETAIL));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeaderString("WWW-Authenticate")).isEqualTo("Bearer");
        assertThat(response.getMediaType().toString()).startsWith("application/json");
        String body = (String) response.getEntity();
        assertThat(body).contains("\"code\":\"UNAUTHORIZED\"");
        assertThat(body).contains("\"message\":\"Authentication required\"");
        assertThat(body).contains("\"timestamp\":\"");
        assertThat(body).doesNotContain(SECRET_DETAIL);
    }

    @Test
    void accessDenied_is403_withSpecBody_andNoChallenge() {
        Response response = new BankSecurityExceptionMapper.Forbidden()
                .toResponse(new AccessDeniedException(SECRET_DETAIL));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeaderString("WWW-Authenticate")).isNull();
        assertThat(response.getMediaType().toString()).startsWith("application/json");
        String body = (String) response.getEntity();
        assertThat(body).contains("\"code\":\"ACCESS_DENIED\"");
        assertThat(body).contains("\"message\":\"Access denied\"");
        assertThat(body).contains("\"timestamp\":\"");
        assertThat(body).doesNotContain(SECRET_DETAIL);
    }
}

