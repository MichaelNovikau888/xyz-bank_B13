package com.bank.history.resource;

import com.bank.history.entity.History;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.text.MessageFormat;
import java.time.LocalDateTime;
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
 * Матрица доступа history-service (SPEC §2, приёмка B11): 5 путей × {без токена → 401, USER → 403,
 * OPERATOR → 200, ADMIN → 200}. Образец — {@code PaymentAccessMatrixTest} / {@code ProfileAccessMatrixTest}.
 * Запросы идут через rest-assured сквозь весь фильтр {@code bank-security-quarkus} с настоящими токенами
 * {@link TestTokens}.
 *
 * <p>Здесь же — эксперимент design.md п. 7 (решение по {@code GenericExceptionMapper}): класс
 * {@link CatchAll} проверяет, что сервисный catch-all {@code ExceptionMapper<Exception>} не перехватывает
 * {@code UnauthorizedException}/{@code AccessDeniedException} из {@code bank-security-quarkus} и ответы остаются
 * 401/403 с телом {@code {code,message,timestamp}}, а не 500 «Internal server error».
 *
 * <p>У каждого теста своя запись истории (создаётся в {@link #seed()}): пути {@code /service/{name}},
 * {@code /type/{eventType}} и {@code /transfer/{id}} отвечают 404 на несуществующие значения, поэтому для «200» данные
 * должны существовать. {@code typ ≠ access → 401} не продублировано: {@code TestTokens} такой токен не выпускает,
 * правило проверяет {@code JwtVerifierTest} ядра.
 */
@QuarkusTest
@DisplayName("history-service — матрица доступа (роль × ресурс)")
class HistoryAccessMatrixTest {

    private static final String SERVICE = "matrix-service";
    private static final String EVENT_TYPE = "MATRIX_EVENT";
    private static final long TRANSFER_AUDIT_ID = 770_001L;

    @BeforeEach
    @Transactional
    void seed() {
        History h = new History();
        h.setServiceName(SERVICE);
        h.setEventType(EVENT_TYPE);
        h.setEventData("{\"payload\":\"matrix\"}");
        h.setTransferAuditId(TRANSFER_AUDIT_ID);
        h.setContentHash("matrix-" + System.nanoTime());
        h.setCreatedAt(LocalDateTime.now());
        History.persist(h);
    }

    /** Все 5 путей {@code HistoryResource}. */
    private static List<String> paths() {
        return List.of(
                "/api/history",
                "/api/history/service/" + SERVICE,
                "/api/history/type/" + EVENT_TYPE,
                "/api/history/transfer/" + TRANSFER_AUDIT_ID,
                "/api/history/recent");
    }

    /** Статус ответа; {@code token == null} — запрос без заголовка Authorization. */
    private static int status(String token, String path) {
        if (token == null) {
            return given().when().get(path).then().extract().statusCode();
        }
        return given().header("Authorization", TestTokens.bearer(token))
                .when().get(path).then().extract().statusCode();
    }

    /** Все пути отвечают ожидаемым статусом; при расхождении сообщение называет путь. */
    private static void expectAll(String token, int expected) {
        for (String path : paths()) {
            assertThat(status(token, path)).as("GET %s", path).isEqualTo(expected);
        }
    }

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Nested
    @DisplayName("Нет валидного токена → 401")
    class Unauthenticated {

        @Test
        @DisplayName("без токена → 401 на всех 5 путях")
        void noToken_401() {
            expectAll(null, 401);
        }

        @Test
        @DisplayName("пустой Authorization и токен без префикса Bearer → 401")
        void malformedHeader_401() {
            given().header("Authorization", "")
                    .when().get("/api/history").then().statusCode(401);
            given().header("Authorization", TestTokens.admin())
                    .when().get("/api/history").then().statusCode(401);
        }

        @Test
        @DisplayName("просроченный токен → 401")
        void expiredToken_401() {
            expectAll(TestTokens.expired(Role.ADMIN), 401);
        }

        @Test
        @DisplayName("токен с чужой подписью → 401")
        void foreignSignature_401() {
            expectAll(TestTokens.signedWithOtherSecret(Role.ADMIN), 401);
        }
    }

    // ── USER → 403 ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("USER → 403 на всех 5 путях (журнал истории — только персонал)")
    void user_403() {
        expectAll(TestTokens.user(1L), 403);
    }

    // ── OPERATOR / ADMIN → 200 ────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR → 200 на всех 5 путях")
    void operator_200() {
        expectAll(TestTokens.operator(), 200);
    }

    @Test
    @DisplayName("ADMIN → 200 на всех 5 путях")
    void admin_200() {
        expectAll(TestTokens.admin(), 200);
    }

    @Test
    @DisplayName("OPERATOR и ADMIN получают данные, а не только статус (запись из seed() в ответе)")
    void staff_getsData() {
        for (String token : List.of(TestTokens.operator(), TestTokens.admin())) {
            given().header("Authorization", TestTokens.bearer(token))
                    .when().get("/api/history/service/" + SERVICE)
                    .then().statusCode(200)
                    .body("content[0].serviceName", equalTo(SERVICE))
                    .body("content[0].eventType", equalTo(EVENT_TYPE));
        }
    }

    @Test
    @DisplayName("доменные ошибки у персонала не изменились: неизвестный сервис → 404 в формате history")
    void staff_domainErrorsStillMapped() {
        given().header("Authorization", TestTokens.bearer(TestTokens.operator()))
                .when().get("/api/history/service/no-such-service-b11")
                .then().statusCode(404)
                .body("status", equalTo(404))
                .body("message", containsString("no-such-service-b11"));
    }

    // ── Аудит ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("доступ персонала к журналу не аудируется (общий журнал, не данные одного клиента; SPEC §4.4)")
    void staffAccess_notAudited() {
        String logged = captureStaffAudit(() -> {
            expectAll(TestTokens.operator(), 200);
            expectAll(TestTokens.admin(), 200);
        });

        assertThat(logged).doesNotContain("STAFF_ACCESS");
    }

    // ── Эксперимент design.md п. 7: catch-all GenericExceptionMapper ──────────

    @Nested
    @DisplayName("GenericExceptionMapper (catch-all) не перехватывает отказы безопасности")
    class CatchAll {

        @Test
        @DisplayName("403 от requireStaff() — тело {code,message,timestamp}, а не 500 «Internal server error»")
        void accessDenied_isNot500() {
            given().header("Authorization", TestTokens.bearer(TestTokens.user(1L)))
                    .when().get("/api/history")
                    .then().statusCode(403)
                    .body("code", equalTo("ACCESS_DENIED"))
                    .body("message", equalTo("Access denied"))
                    .body("timestamp", notNullValue())
                    .body(not(containsString("Internal server error")));
        }

        @Test
        @DisplayName("401 от фильтра — тело {code,message,timestamp}, а не 500, заголовок WWW-Authenticate: Bearer")
        void unauthorized_isNot500() {
            given().when().get("/api/history")
                    .then().statusCode(401)
                    .header("WWW-Authenticate", equalTo("Bearer"))
                    .body("code", equalTo("UNAUTHORIZED"))
                    .body("message", equalTo("Authentication required"))
                    .body("timestamp", notNullValue())
                    .body(not(containsString("Internal server error")));
        }
    }

    /**
     * Выполняет {@code action} и возвращает всё, что за это время ушло в логгер аудита ядра
     * ({@code LogRecord#getMessage()} отдаёт шаблон до подстановки, поэтому параметры подставляются здесь).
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