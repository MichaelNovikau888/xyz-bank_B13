package com.bank.notification.client;

import com.bank.security.JwtSettings;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("ProfileServiceAuthFilter unit tests")
class ProfileServiceAuthFilterTest {

    private static final JwtSettings SETTINGS = new JwtSettings(
            Base64.getEncoder().encodeToString(
                    "0123456789abcdef0123456789abcdef0123".getBytes(StandardCharsets.UTF_8)),
            "xyzbank-authorization",
            "xyzbank");

    private static MultivaluedMap<String, Object> run(String uri) {
        ClientRequestContext ctx = mock(ClientRequestContext.class);
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();
        when(ctx.getUri()).thenReturn(URI.create(uri));
        when(ctx.getHeaders()).thenReturn(headers);
        new ProfileServiceAuthFilter(SETTINGS).filter(ctx);
        return headers;
    }

    private static String payload(String bearer) {
        String token = bearer.substring("Bearer ".length());
        String[] parts = token.split("\\.");
        assertEquals(3, parts.length, "JWT должен состоять из трёх частей");
        return new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("числовой id в пути: Authorization с токеном USER на этот profileId")
    void numericId_addsBearerWithProfileId() {
        MultivaluedMap<String, Object> headers = run("http://localhost:8094/api/profiles/42");

        String auth = (String) headers.getFirst("Authorization");
        assertTrue(auth != null && auth.startsWith("Bearer "));

        String json = payload(auth);
        assertTrue(json.contains("\"profileId\":42"), json);
        assertTrue(json.contains("ROLE_USER"), json);
        assertTrue(json.contains("\"sub\":\"notification-service\""), json);
        assertTrue(json.contains("\"iss\":\"xyzbank-authorization\""), json);
    }

    @Test
    @DisplayName("разные id дают токены на разные профили")
    void differentIds_differentProfileClaims() {
        String a = payload((String) run("http://h/api/profiles/7").getFirst("Authorization"));
        String b = payload((String) run("http://h/api/profiles/8").getFirst("Authorization"));
        assertTrue(a.contains("\"profileId\":7"), a);
        assertTrue(b.contains("\"profileId\":8"), b);
    }

    @Test
    @DisplayName("нечисловой id: заголовок не добавляется")
    void nonNumericId_noHeader() {
        MultivaluedMap<String, Object> headers = run("http://localhost:8094/api/profiles/abc");
        assertNull(headers.getFirst("Authorization"));
    }
}
