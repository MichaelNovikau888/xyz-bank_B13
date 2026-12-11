package com.bank.notification.resource;

import com.bank.notification.service.PushNotificationService;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Матрица доступа POST /api/v1/push/register (SPEC §2, приёмка B12; design B12, решение 3):
 * USER — только свой {@code clientId}; ADMIN — любой; OPERATOR — никакой (403, без аудита); без токена — 401.
 *
 * <p>{@link PushNotificationService} подменён моком: так матрица не зависит от Redis, а «после 403 токен не
 * сохранён» проверяется напрямую — {@code registerPushToken} не вызывается. Запросы идут через rest-assured сквозь
 * весь фильтр {@code bank-security-quarkus} с настоящими токенами {@link TestTokens}.
 */
@QuarkusTest
@DisplayName("notification-service — матрица доступа: регистрация push-токена (роль × clientId)")
class PushTokenAccessMatrixTest {

    private static final String REGISTER_URL = "/api/v1/push/register";
    private static final String PUSH_TOKEN = "fcm-token-matrix-secret-value";

    @InjectMock
    PushNotificationService pushService;

    private static String bearer(String token) {
        return TestTokens.bearer(token);
    }

    private static String body(String clientId) {
        return "{\"clientId\":\"" + clientId + "\",\"pushToken\":\"" + PUSH_TOKEN + "\",\"deviceType\":\"android\"}";
    }

    private void assertNothingStored() {
        verify(pushService, never()).registerPushToken(anyString(), anyString(), anyString());
    }

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 с телом §4.2, токен не сохранён")
    void noToken_401() {
        given().contentType("application/json").body(body("42"))
                .when().post(REGISTER_URL)
                .then().statusCode(401)
                .header("WWW-Authenticate", "Bearer")
                .body("code", equalTo("UNAUTHORIZED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue());
        assertNothingStored();
    }

    @Test
    @DisplayName("Просроченный токен и токен с чужой подписью → 401, токен не сохранён")
    void invalidTokens_401() {
        given().header("Authorization", bearer(TestTokens.expired(Role.USER)))
                .contentType("application/json").body(body("1"))
                .when().post(REGISTER_URL).then().statusCode(401);
        given().header("Authorization", bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)))
                .contentType("application/json").body(body("1"))
                .when().post(REGISTER_URL).then().statusCode(401);
        assertNothingStored();
    }

    // ── USER: свой → 200, чужой → 403 ────────────────────────────────────────

    @Test
    @DisplayName("USER со своим clientId → 200, токен сохранён на этого клиента")
    void user_ownClientId_200() {
        given().header("Authorization", bearer(TestTokens.user(42)))
                .contentType("application/json").body(body("42"))
                .when().post(REGISTER_URL)
                .then().statusCode(200)
                .body("clientId", equalTo("42"))
                .body("message", notNullValue());

        verify(pushService, times(1)).registerPushToken("42", PUSH_TOKEN, "android");
    }

    @Test
    @DisplayName("USER с чужим clientId → 403, токен не сохранён, тело без деталей токена и push-токена")
    void user_foreignClientId_403() {
        String token = TestTokens.user(42);
        given().header("Authorization", bearer(token))
                .contentType("application/json").body(body("43"))
                .when().post(REGISTER_URL)
                .then().statusCode(403)
                .body("code", equalTo("ACCESS_DENIED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue())
                .body(not(containsString(token)))
                .body(not(containsString(PUSH_TOKEN)));

        assertNothingStored();
    }

    @Test
    @DisplayName("USER пишет свой id с ведущим нулём → 200, но сохраняется канонический ключ, а не сырая строка")
    void user_alternativeSpelling_storedUnderCanonicalKey() {
        given().header("Authorization", bearer(TestTokens.user(42)))
                .contentType("application/json").body(body("042"))
                .when().post(REGISTER_URL)
                .then().statusCode(200)
                .body("clientId", equalTo("42"));

        verify(pushService, times(1)).registerPushToken("42", PUSH_TOKEN, "android");
        verify(pushService, never()).registerPushToken(eq("042"), anyString(), anyString());
    }

    // ── ADMIN: любой → 200 ───────────────────────────────────────────────────

    @Test
    @DisplayName("ADMIN регистрирует токен на любой clientId → 200")
    void admin_anyClientId_200() {
        given().header("Authorization", bearer(TestTokens.admin()))
                .contentType("application/json").body(body("42"))
                .when().post(REGISTER_URL)
                .then().statusCode(200).body("clientId", equalTo("42"));
        given().header("Authorization", bearer(TestTokens.admin()))
                .contentType("application/json").body(body("777"))
                .when().post(REGISTER_URL)
                .then().statusCode(200).body("clientId", equalTo("777"));

        verify(pushService, times(1)).registerPushToken("42", PUSH_TOKEN, "android");
        verify(pushService, times(1)).registerPushToken("777", PUSH_TOKEN, "android");
    }

    // ── OPERATOR: никакой → 403, без аудита ──────────────────────────────────

    @Test
    @DisplayName("OPERATOR с любым clientId → 403, токен не сохранён, STAFF_ACCESS не пишется")
    void operator_anyClientId_403_noAudit() {
        try (StaffAccessLog log = new StaffAccessLog()) {
            given().header("Authorization", bearer(TestTokens.operator()))
                    .contentType("application/json").body(body("42"))
                    .when().post(REGISTER_URL)
                    .then().statusCode(403).body("code", equalTo("ACCESS_DENIED"));
            given().header("Authorization", bearer(TestTokens.operator()))
                    .contentType("application/json").body(body("9000"))
                    .when().post(REGISTER_URL)
                    .then().statusCode(403);

            assertThat(log.text()).doesNotContain("STAFF_ACCESS");
        }
        assertNothingStored();
    }

    // ── Нечисловой clientId → 400 ────────────────────────────────────────────

    @Test
    @DisplayName("Нечисловой clientId в теле → 400 для USER, ADMIN и OPERATOR (разбор — до проверки прав), токен не сохранён")
    void nonNumericClientId_400() {
        given().header("Authorization", bearer(TestTokens.user(42)))
                .contentType("application/json").body(body("client-42"))
                .when().post(REGISTER_URL)
                .then().statusCode(400).body("error", notNullValue());
        given().header("Authorization", bearer(TestTokens.admin()))
                .contentType("application/json").body(body("12abc"))
                .when().post(REGISTER_URL)
                .then().statusCode(400).body("error", notNullValue());
        given().header("Authorization", bearer(TestTokens.operator()))
                .contentType("application/json").body(body("client-42"))
                .when().post(REGISTER_URL)
                .then().statusCode(400).body("error", notNullValue());

        assertNothingStored();
    }

    // ── Вспомогательное ──────────────────────────────────────────────────────

    /** Собирает отформатированные сообщения логгера аудита ядра; закрывается — логгер возвращается в исходное состояние. */
    private static final class StaffAccessLog implements AutoCloseable {

        private final Logger logger = Logger.getLogger("com.bank.security.StaffAccess");
        private final List<String> lines = new ArrayList<>();
        private final Level previousLevel = logger.getLevel();
        private final Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(new SimpleFormatter().formatMessage(record));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        StaffAccessLog() {
            logger.setLevel(Level.ALL);
            logger.addHandler(handler);
        }

        String text() {
            return String.join(" | ", lines);
        }

        @Override
        public void close() {
            logger.removeHandler(handler);
            logger.setLevel(previousLevel);
        }
    }
}


