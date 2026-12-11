package com.bank.notification.resource;

import com.bank.notification.entity.NotificationRecord;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Матрица доступа GET /api/v1/notifications/{clientId} (SPEC §2, приёмка B12): роль × клиент.
 * Образец — {@code ProfileAccessMatrixTest} (B10) и {@code PaymentAccessMatrixTest} (B6). Запросы идут через
 * rest-assured сквозь весь фильтр {@code bank-security-quarkus} с настоящими токенами {@link TestTokens}.
 *
 * <p>У каждого теста свой клиент (уникальный числовой id), БД не чистится — тесты не мешают ни друг другу, ни
 * {@code NotificationResourceTest}. {@code typ ≠ access → 401} здесь не дублируется: {@code TestTokens} такой токен
 * не выпускает, правило проверено в {@code JwtVerifierTest} ядра.
 *
 * <p>notification-service не регистрирует свой {@code StaffAccessAuditor} (B12 не включает его в объём блока),
 * поэтому аудит персонала идёт через {@code LoggingStaffAccessAuditor} по умолчанию (INFO-лог {@code STAFF_ACCESS}) и
 * проверяется перехватом {@code java.util.logging}, как в B10.
 */
@QuarkusTest
@DisplayName("notification-service — матрица доступа: история уведомлений (роль × клиент)")
class NotificationAccessMatrixTest {

    private static final AtomicLong NEXT_ID = new AtomicLong(7_000_000L);

    private static String url(String clientId) {
        return "/api/v1/notifications/" + clientId;
    }

    private static long newClient() {
        return NEXT_ID.incrementAndGet();
    }

    private static String bearer(String token) {
        return TestTokens.bearer(token);
    }

    @Transactional
    void persist(long paymentId, String clientId) {
        new NotificationRecord(paymentId, clientId, "COMPLETED",
                new BigDecimal("1000.00"), "RUB", "40817810099910004312", null).persist();
    }

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 с телом §4.2 {code,message,timestamp} и WWW-Authenticate")
    void noToken_401() {
        long client = newClient();
        given().when().get(url(String.valueOf(client)))
                .then().statusCode(401)
                .header("WWW-Authenticate", "Bearer")
                .body("code", equalTo("UNAUTHORIZED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue());
    }

    @Test
    @DisplayName("Просроченный токен → 401")
    void expiredToken_401() {
        given().header("Authorization", bearer(TestTokens.expired(Role.USER)))
                .when().get(url("1"))
                .then().statusCode(401);
    }

    @Test
    @DisplayName("Токен с чужой подписью → 401")
    void foreignSignature_401() {
        given().header("Authorization", bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)))
                .when().get(url(String.valueOf(newClient())))
                .then().statusCode(401);
    }

    @Test
    @DisplayName("Нечисловой clientId без токена → 401 (фильтр отвечает раньше ресурса)")
    void nonNumericClientId_withoutToken_401() {
        given().when().get(url("not-a-number")).then().statusCode(401);
    }

    // ── USER: свои → 200, чужие → 403 ────────────────────────────────────────

    @Test
    @DisplayName("USER со своим clientId → 200, видит свои записи")
    void user_ownClient_200() {
        long client = newClient();
        persist(client * 10 + 1, String.valueOf(client));
        persist(client * 10 + 2, String.valueOf(client));

        given().header("Authorization", bearer(TestTokens.user(client)))
                .when().get(url(String.valueOf(client)))
                .then().statusCode(200)
                .body("total", equalTo(2))
                .body("content", hasSize(2));
    }

    @Test
    @DisplayName("USER с чужим clientId → 403, тело §4.2 без деталей токена, записей чужого клиента нет в ответе")
    void user_foreignClient_403() {
        long owner = newClient();
        long stranger = newClient();
        persist(owner * 10 + 1, String.valueOf(owner));

        String token = TestTokens.user(stranger);
        given().header("Authorization", bearer(token))
                .when().get(url(String.valueOf(owner)))
                .then().statusCode(403)
                .body("code", equalTo("ACCESS_DENIED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue())
                .body(not(containsString(token)))
                .body(not(containsString("Bearer")))
                .body(not(containsString("content")));
    }

    @Test
    @DisplayName("USER обращается к своему clientId в другой записи (ведущие нули) → читает только свои записи")
    void user_alternativeSpelling_readsOnlyOwnRecords() {
        long client = newClient();
        String alternative = "0" + client; // разбирается как тот же числовой id
        persist(client * 10 + 1, String.valueOf(client));
        // запись, у которой clientId — именно строка с ведущим нулём: это другой владелец, а не «свой»
        persist(client * 10 + 2, alternative);

        given().header("Authorization", bearer(TestTokens.user(client)))
                .when().get(url(alternative))
                .then().statusCode(200)
                .body("total", equalTo(1))
                .body("content", hasSize(1))
                .body("content[0].paymentId", equalTo((int) (client * 10 + 1)));
    }

    // ── Персонал: любой клиент → 200 + аудит ─────────────────────────────────

    @Test
    @DisplayName("OPERATOR и ADMIN видят чужого клиента → 200, чтение аудируется (STAFF_ACCESS)")
    void staff_anyClient_200_andAudited() {
        long owner = newClient();
        persist(owner * 10 + 1, String.valueOf(owner));

        String[] tokens = {TestTokens.operator(), TestTokens.admin()};
        String[] roles = {"OPERATOR", "ADMIN"};
        for (int i = 0; i < tokens.length; i++) {
            try (StaffAccessLog log = new StaffAccessLog()) {
                given().header("Authorization", bearer(tokens[i]))
                        .when().get(url(String.valueOf(owner)))
                        .then().statusCode(200)
                        .body("total", equalTo(1));

                String logged = log.text();
                assertThat(logged).contains("STAFF_ACCESS");
                assertThat(logged).contains("role=" + roles[i]);
                assertThat(logged).contains("target=" + owner);
                assertThat(logged).contains("/api/v1/notifications/" + owner);
            }
        }
    }

    @Test
    @DisplayName("Клиент, читающий свои данные, не аудируется (аудит — только для персонала)")
    void user_ownClient_notAudited() {
        long client = newClient();
        try (StaffAccessLog log = new StaffAccessLog()) {
            given().header("Authorization", bearer(TestTokens.user(client)))
                    .when().get(url(String.valueOf(client)))
                    .then().statusCode(200);

            assertThat(log.text()).doesNotContain("target=" + client);
        }
    }

    // ── Нечисловой clientId → 400 ────────────────────────────────────────────

    @Test
    @DisplayName("Нечисловой clientId → 400 и для USER, и для персонала; проверка доступа не выполняется (аудита нет)")
    void nonNumericClientId_400_noAccessCheck() {
        try (StaffAccessLog log = new StaffAccessLog()) {
            given().header("Authorization", bearer(TestTokens.user(newClient())))
                    .when().get(url("client-42"))
                    .then().statusCode(400).body("error", notNullValue());
            given().header("Authorization", bearer(TestTokens.operator()))
                    .when().get(url("client-42"))
                    .then().statusCode(400).body("error", notNullValue());
            given().header("Authorization", bearer(TestTokens.admin()))
                    .when().get(url("12abc"))
                    .then().statusCode(400).body("error", notNullValue());

            // requireSelfOrStaff не вызывался: персонал не оставил записи STAFF_ACCESS
            assertThat(log.text()).doesNotContain("STAFF_ACCESS");
        }
    }

    // ── Перехват STAFF_ACCESS (java.util.logging, как в B10 и в тесте ядра) ──

    /** Собирает отформатированные сообщения логгера аудита ядра; закрывается — логгер возвращается в исходное состояние. */
    private static final class StaffAccessLog implements AutoCloseable {

        private final Logger logger = Logger.getLogger("com.bank.security.StaffAccess");
        private final List<String> lines = new ArrayList<>();
        private final Level previousLevel = logger.getLevel();
        private final Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                // не getMessage(): там сырой шаблон «actor={0} …» без значений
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


