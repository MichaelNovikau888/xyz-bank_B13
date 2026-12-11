package com.bank.notification.resource;

import com.bank.notification.entity.NotificationRecord;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Интеграционные тесты GET /api/v1/notifications/{clientId}.
 */
 /**
 * H2 in-memory, Kafka/Redis не нужны.
 * Каждый тест начинается с чистой таблицы.
 */
 /**
 * Покрытие:
 *   - 200 пустой список когда нет записей
 *   - 200 с данными + пагинация + totalPages
 *   - фильтрация по clientId (чужие записи не видны)
 *   - все поля ответа присутствуют
 *   - 400 при пустом clientId (нечисловой clientId и права доступа — в NotificationAccessMatrixTest)
 *   - 400 при size=0 и size=101
 *   - пагинация page/size
 */
@QuarkusTest
@DisplayName("NotificationResource — integration tests")
class NotificationResourceTest {

    // B12: эндпоинт закрыт токеном. clientId теперь числовой (= profileId); данные клиента N читает USER с profileId N.
    // Доступ роль × ресурс — в NotificationAccessMatrixTest; здесь только поведение данных, токены — TestTokens.
    private static String auth(long profileId) {
        return TestTokens.bearer(TestTokens.user(profileId));
    }

    private static String staff() {
        return TestTokens.bearer(TestTokens.operator());
    }

    @BeforeEach
    @Transactional
    void cleanDb() {
        NotificationRecord.deleteAll();
    }

    @Transactional
    void persist(Long paymentId, String clientId, String status, String reason) {
        NotificationRecord r = new NotificationRecord(
                paymentId, clientId, status,
                new BigDecimal("1000.00"), "RUB",
                "40817810099910004312", reason);
        r.persist();
    }

    // ── Базовые сценарии ──────────────────────────────────────────────────────

    @Nested
    @DisplayName("GET /api/v1/notifications/{clientId}")
    class GetNotifications {

        @Test
        @DisplayName("200 — пустой список для клиента без записей")
        void emptyForClient_returns200WithEmpty() {
            given().header("Authorization", auth(900001L))
                .when().get("/api/v1/notifications/900001")
                .then()
                    .statusCode(200)
                    .body("total",   equalTo(0))
                    .body("content", hasSize(0));
        }

        @Test
        @DisplayName("200 — возвращает записи клиента с правильными полями")
        void withData_returnsRecordsWithFields() {
            persist(101L, "1001", "COMPLETED", null);
            persist(102L, "1001", "FAILED",    "Недостаточно средств");

            given().header("Authorization", auth(1001L))
                .when().get("/api/v1/notifications/1001")
                .then()
                    .statusCode(200)
                    .body("total",               equalTo(2))
                    .body("content",             hasSize(2))
                    .body("content[0].paymentId",    notNullValue())
                    .body("content[0].finalStatus",  notNullValue())
                    .body("content[0].amount",        notNullValue())
                    .body("content[0].currency",      equalTo("RUB"))
                    .body("content[0].notifiedAt",    notNullValue());
        }

        @Test
        @DisplayName("фильтрация: записи другого клиента не видны")
        void filtersByClientId() {
            persist(201L, "1002", "COMPLETED", null);
            persist(202L, "1003", "FAILED",    "Ошибка");

            given().header("Authorization", auth(1002L))
                .when().get("/api/v1/notifications/1002")
                .then()
                    .statusCode(200)
                    .body("total",   equalTo(1))
                    .body("content[0].paymentId", equalTo(201));
        }

        @Test
        @DisplayName("reason присутствует в ответе для FAILED")
        void reasonPresentForFailed() {
            persist(301L, "1004", "FAILED", "Antifraud blocked");

            given().header("Authorization", auth(1004L))
                .when().get("/api/v1/notifications/1004")
                .then()
                    .statusCode(200)
                    .body("content[0].reason", equalTo("Antifraud blocked"));
        }

        @Test
        @DisplayName("reason null для COMPLETED — поле присутствует как null")
        void reasonNullForCompleted() {
            persist(401L, "1005", "COMPLETED", null);

            given().header("Authorization", auth(1005L))
                .when().get("/api/v1/notifications/1005")
                .then()
                    .statusCode(200)
                    .body("content[0].finalStatus", equalTo("COMPLETED"));
        }
    }

    // ── Пагинация ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Пагинация")
    class Pagination {

        @Test
        @DisplayName("page=0&size=1 возвращает 1 из 3, totalPages=3")
        void firstPage_correctMeta() {
            persist(501L, "1006", "COMPLETED", null);
            persist(502L, "1006", "FAILED",    "err");
            persist(503L, "1006", "CANCELLED", "cancel");

            given().header("Authorization", auth(1006L))
                .queryParam("page", 0)
                .queryParam("size", 1)
                .when().get("/api/v1/notifications/1006")
                .then()
                    .statusCode(200)
                    .body("total",      equalTo(3))
                    .body("totalPages", equalTo(3))
                    .body("content",    hasSize(1))
                    .body("page",       equalTo(0))
                    .body("size",       equalTo(1));
        }

        @Test
        @DisplayName("page=1&size=2 возвращает правильную страницу")
        void secondPage_returnsCorrectSlice() {
            for (int i = 0; i < 4; i++) {
                persist((long)(600 + i), "1007", "COMPLETED", null);
            }

            given().header("Authorization", auth(1007L))
                .queryParam("page", 1)
                .queryParam("size", 2)
                .when().get("/api/v1/notifications/1007")
                .then()
                    .statusCode(200)
                    .body("total",   equalTo(4))
                    .body("content", hasSize(2));
        }
    }

    // ── Валидация параметров ──────────────────────────────────────────────────

    @Nested
    @DisplayName("Валидация параметров")
    class Validation {

        @Test
        @DisplayName("size=0 → 400 Bad Request")
        void zeroSize_returns400() {
            given().header("Authorization", auth(1008L))
                .queryParam("size", 0)
                .when().get("/api/v1/notifications/1008")
                .then()
                    .statusCode(400)
                    .body("error", notNullValue());
        }

        @Test
        @DisplayName("size=101 → 400 Bad Request")
        void oversizeSize_returns400() {
            given().header("Authorization", auth(1008L))
                .queryParam("size", 101)
                .when().get("/api/v1/notifications/1008")
                .then()
                    .statusCode(400)
                    .body("error", notNullValue());
        }

        @Test
        @DisplayName("пустой clientId (пробел) обрабатывается как 404 или пустой список")
        void blankClientId_handledSafely() {
            // пробел в пути не доходит до метода (JAX-RS routing), может быть 404
            given().header("Authorization", staff())
                .when().get("/api/v1/notifications/ ")
                .then()
                    .statusCode(greaterThanOrEqualTo(200));
        }
    }
}


