package com.bank.report.resource;

import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.text.MessageFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Матрица доступа report-service (SPEC §2, приёмка B11): роль × ресурс. Запросы идут через rest-assured сквозь весь
 * фильтр {@code bank-security-quarkus} с настоящими токенами {@link TestTokens}; свой разбор токена и профиль,
 * отключавший проверки, удалены.
 *
 * <p>Матрица обходит <b>все</b> пути отчётов (5 клиентских и 7 банковских), а не по одному образцу на группу, — иначе
 * забытая проверка в одном из методов {@code ReportResource} осталась бы незамеченной.
 *
 * <p>{@code typ ≠ access → 401} здесь не продублировано: {@code TestTokens} такой токен не выпускает, правило
 * проверяет {@code JwtVerifierTest} ядра (как в {@code PaymentAccessMatrixTest}).
 *
 * <p>Аудит персонала: report-service не регистрирует свой {@code StaffAccessAuditor}, поэтому действует
 * {@code LoggingStaffAccessAuditor} по умолчанию (INFO-лог {@code STAFF_ACCESS}); он проверяется перехватом
 * {@code java.util.logging}.
 */
@QuarkusTest
@DisplayName("ReportResource — матрица доступа (роль × ресурс)")
class ReportResourceAuthTest {

    private static final long CLIENT = 42L;
    private static final long OTHER_CLIENT = 99L;

    private static final String BASE = "/api/v1/reports";

    private static final String TODAY = LocalDate.now().toString();

    // ── Пути ──────────────────────────────────────────────────────────────────

    /** Все 5 клиентских путей {@code /client/{clientId}/...}. */
    private static List<String> clientPaths(long clientId) {
        String c = BASE + "/client/" + clientId;
        return List.of(
                c + "/payments/day?date=" + TODAY,
                c + "/transfers/day?date=" + TODAY,
                c + "/summary/day?date=" + TODAY,
                c + "/summary/week?date=" + TODAY,
                c + "/summary/month?date=" + TODAY);
    }

    /** Все 7 банковских путей {@code /bank/...}. */
    private static List<String> bankPaths() {
        String b = BASE + "/bank";
        return List.of(
                b + "/payments/day?date=" + TODAY,
                b + "/transfers/day?date=" + TODAY,
                b + "/summary/day?date=" + TODAY,
                b + "/summary/week?date=" + TODAY,
                b + "/summary/month?date=" + TODAY,
                b + "/daily?date=" + TODAY,
                b + "/partitions/health");
    }

    private static List<String> allPaths() {
        List<String> all = new ArrayList<>(clientPaths(CLIENT));
        all.addAll(bankPaths());
        return all;
    }

    // ── Вызовы ────────────────────────────────────────────────────────────────

    /** Статус ответа; {@code token == null} — запрос без заголовка Authorization. */
    private static int status(String token, String path) {
        if (token == null) {
            return given().when().get(path).then().extract().statusCode();
        }
        return given().header("Authorization", TestTokens.bearer(token))
                .when().get(path).then().extract().statusCode();
    }

    /** Все пути из списка отвечают ожидаемым статусом; при расхождении сообщение называет путь. */
    private static void expectAll(String token, List<String> paths, int expected) {
        for (String path : paths) {
            assertThat(status(token, path)).as("GET %s", path).isEqualTo(expected);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 401 — нет субъекта
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Нет валидного токена → 401")
    class Unauthenticated {

        @Test
        @DisplayName("без токена → 401 на всех 12 путях")
        void noToken_401_everywhere() {
            expectAll(null, allPaths(), 401);
        }

        @Test
        @DisplayName("401 — тело по §4.2 (code, message, timestamp), заголовок WWW-Authenticate: Bearer")
        void noToken_bodyAndHeader() {
            given().when().get(clientPaths(CLIENT).get(0))
                    .then().statusCode(401)
                    .header("WWW-Authenticate", equalTo("Bearer"))
                    .body("code", equalTo("UNAUTHORIZED"))
                    .body("message", equalTo("Authentication required"))
                    .body("timestamp", notNullValue());
        }

        @Test
        @DisplayName("пустой Authorization → 401")
        void emptyAuthorization_401() {
            given().header("Authorization", "")
                    .when().get(clientPaths(CLIENT).get(0))
                    .then().statusCode(401);
        }

        @Test
        @DisplayName("токен без префикса Bearer → 401")
        void noBearerPrefix_401() {
            given().header("Authorization", TestTokens.user(CLIENT))
                    .when().get(clientPaths(CLIENT).get(0))
                    .then().statusCode(401);
        }

        @Test
        @DisplayName("просроченный токен → 401 (клиентский и банковский путь)")
        void expiredToken_401() {
            String expired = TestTokens.expired(Role.ADMIN);
            assertThat(status(expired, clientPaths(CLIENT).get(0))).isEqualTo(401);
            assertThat(status(expired, bankPaths().get(0))).isEqualTo(401);
        }

        @Test
        @DisplayName("токен с чужой подписью → 401 (клиентский и банковский путь)")
        void foreignSignature_401() {
            String foreign = TestTokens.signedWithOtherSecret(Role.ADMIN);
            assertThat(status(foreign, clientPaths(CLIENT).get(0))).isEqualTo(401);
            assertThat(status(foreign, bankPaths().get(0))).isEqualTo(401);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // /client/{clientId}/... — свои данные или персонал
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("/client/{clientId}/... — свой клиент или персонал")
    class ClientReports {

        @Test
        @DisplayName("USER, свой clientId → 200 на всех 5 путях")
        void user_own_200() {
            expectAll(TestTokens.user(CLIENT), clientPaths(CLIENT), 200);
        }

        @Test
        @DisplayName("USER, чужой clientId → 403 на всех 5 путях")
        void user_foreign_403() {
            expectAll(TestTokens.user(CLIENT), clientPaths(OTHER_CLIENT), 403);
        }

        @Test
        @DisplayName("403 — тело по §4.2 с фиксированным текстом, без деталей")
        void user_foreign_body() {
            given().header("Authorization", TestTokens.bearer(TestTokens.user(CLIENT)))
                    .when().get(clientPaths(OTHER_CLIENT).get(0))
                    .then().statusCode(403)
                    .body("code", equalTo("ACCESS_DENIED"))
                    .body("message", equalTo("Access denied"))
                    .body(not(containsString("mismatch")))
                    .body(not(containsString("ROLE_")));
        }

        @Test
        @DisplayName("OPERATOR, любой clientId → 200 на всех 5 путях (раньше код отвечал ошибкой)")
        void operator_anyClient_200() {
            expectAll(TestTokens.operator(), clientPaths(OTHER_CLIENT), 200);
            expectAll(TestTokens.operator(), clientPaths(CLIENT), 200);
        }

        @Test
        @DisplayName("ADMIN, любой clientId → 200 на всех 5 путях")
        void admin_anyClient_200() {
            expectAll(TestTokens.admin(), clientPaths(OTHER_CLIENT), 200);
            expectAll(TestTokens.admin(), clientPaths(CLIENT), 200);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // /bank/... — только персонал
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("/bank/... — только OPERATOR и ADMIN")
    class BankReports {

        @Test
        @DisplayName("USER → 403 на всех 7 путях")
        void user_403() {
            expectAll(TestTokens.user(CLIENT), bankPaths(), 403);
        }

        @Test
        @DisplayName("OPERATOR → 200 на всех 7 путях (раньше только ROLE_ADMIN)")
        void operator_200() {
            expectAll(TestTokens.operator(), bankPaths(), 200);
        }

        @Test
        @DisplayName("ADMIN → 200 на всех 7 путях")
        void admin_200() {
            expectAll(TestTokens.admin(), bankPaths(), 200);
        }

        @Test
        @DisplayName("CSV: ADMIN получает text/csv")
        void admin_csvContentType() {
            given().header("Authorization", TestTokens.bearer(TestTokens.admin()))
                    .when().get(BASE + "/bank/daily?date=" + TODAY)
                    .then().statusCode(200)
                    .contentType(containsString("text/csv"));
        }

        @Test
        @DisplayName("403 для USER — тело по §4.2, без упоминания ролей")
        void user_body() {
            given().header("Authorization", TestTokens.bearer(TestTokens.user(CLIENT)))
                    .when().get(bankPaths().get(0))
                    .then().statusCode(403)
                    .body("code", equalTo("ACCESS_DENIED"))
                    .body(not(containsString("ROLE_ADMIN")));
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // Аудит доступа персонала (SPEC §4.4)
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("Аудит доступа персонала")
    class StaffAudit {

        @Test
        @DisplayName("OPERATOR читает отчёт чужого клиента → STAFF_ACCESS с ролью, целью и путём")
        void operator_readsClientReport_isAudited() {
            String logged = captureStaffAudit(() ->
                    assertThat(status(TestTokens.operator(), clientPaths(OTHER_CLIENT).get(0))).isEqualTo(200));

            assertThat(logged).contains("STAFF_ACCESS");
            assertThat(logged).contains("role=OPERATOR");
            assertThat(logged).contains("target=" + OTHER_CLIENT);
            assertThat(logged).contains("/api/v1/reports/client/" + OTHER_CLIENT + "/payments/day");
        }

        @Test
        @DisplayName("ADMIN читает отчёт чужого клиента → STAFF_ACCESS с ролью ADMIN и targetProfileId = clientId")
        void admin_readsClientReport_isAudited() {
            String logged = captureStaffAudit(() ->
                    assertThat(status(TestTokens.admin(), clientPaths(OTHER_CLIENT).get(0))).isEqualTo(200));

            assertThat(logged).contains("STAFF_ACCESS");
            assertThat(logged).contains("role=ADMIN");
            assertThat(logged).contains("target=" + OTHER_CLIENT);
        }

        @Test
        @DisplayName("action в аудите — шаблон пути из @Path (проверка ResourceInfo, «Итог» B9, п. 2)")
        void operator_auditAction_isPathTemplate() {
            String logged = captureStaffAudit(() ->
                    assertThat(status(TestTokens.operator(), clientPaths(OTHER_CLIENT).get(0))).isEqualTo(200));

            assertThat(logged).contains("GET /api/v1/reports/client/{clientId}/payments/day");
        }

        @Test
        @DisplayName("USER читает свой отчёт → аудита нет")
        void user_ownReport_notAudited() {
            String logged = captureStaffAudit(() ->
                    assertThat(status(TestTokens.user(CLIENT), clientPaths(CLIENT).get(0))).isEqualTo(200));

            assertThat(logged).doesNotContain("STAFF_ACCESS");
        }

        @Test
        @DisplayName("общие отчёты /bank/... не относятся к одному клиенту → аудита нет (§4.4)")
        void bankReports_notAudited() {
            String logged = captureStaffAudit(() -> expectAll(TestTokens.admin(), bankPaths(), 200));

            assertThat(logged).doesNotContain("STAFF_ACCESS");
        }

        @Test
        @DisplayName("отказ USER на чужой отчёт → аудита нет (данные не отданы)")
        void user_foreignReport_denied_notAudited() {
            String logged = captureStaffAudit(() ->
                    assertThat(status(TestTokens.user(CLIENT), clientPaths(OTHER_CLIENT).get(0))).isEqualTo(403));

            assertThat(logged).doesNotContain("STAFF_ACCESS");
        }
    }

    /**
     * Выполняет {@code action} и возвращает всё, что за это время ушло в логгер аудита ядра.
     * {@code LoggingStaffAccessAuditor} пишет через {@code MessageFormat}-плейсхолдеры, а
     * {@code LogRecord#getMessage()} возвращает строку до подстановки — поэтому подставляем параметры сами
     * (все они строки, «1,234»-форматирования чисел нет).
     */
    private static String captureStaffAudit(Runnable action) {
        Logger logger = Logger.getLogger("com.bank.security.StaffAccess");
        List<String> records = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                Object[] params = record.getParameters();
                String message = record.getMessage();
                records.add(params == null || params.length == 0 ? message : MessageFormat.format(message, params));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(handler);
        try {
            action.run();
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }
        return String.join("\n", records);
    }
}