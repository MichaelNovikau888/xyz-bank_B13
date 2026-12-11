package com.bank.profile.integration;

import com.bank.profile.entity.Profile;
import com.bank.security.testing.TestTokens;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Интеграционные тесты ProfileResource (profile-service).
 */
 /**
 * Поднимается полный @QuarkusTest-контекст:
 *   - H2 in-memory (тестовый профиль: drop-and-create)
 *   - Kafka → smallrye-in-memory (конфиг в application.properties)
 *   - Liquibase отключён (%test)
 */
 /**
 * Тесты покрывают полный HTTP-цикл:
 *   GET  /api/profiles          — список всех профилей
 *   GET  /api/profiles/{id}     — профиль по ID
 *   POST /api/profiles          — создание профиля
 *   PUT  /api/profiles/{id}     — обновление профиля
 *   DELETE /api/profiles/{id}   — удаление профиля
 */
 /**
 * Проверяется:
 *   - Статусы ответов (200, 201, 204, 400, 404, 409)
 *   - Тела ответов и конкретные поля
 *   - Валидация (@Email на email)
 *   - Уникальность (дублирующий email → 409)
 *   - Здоровье сервиса /q/health
 *
 * <p>B10: каждый запрос к /api/profiles/** требует токен (deny by default); роли/владение подробно
 * покрыты в {@link com.bank.profile.resource.ProfileAccessMatrixTest} — здесь токен берётся по
 * минимальной роли, которой путь разрешён (design.md), чтобы не ослаблять уже имевшиеся проверки
 * бизнес-логики (валидация, уникальность, 404).
 */
@QuarkusTest
@DisplayName("ProfileResource — integration tests")
class ProfileIntegrationTest {

    private static final String ADMIN = TestTokens.bearer(TestTokens.admin());

    @BeforeEach
    @Transactional
    void cleanDb() {
        Profile.deleteAll();
    }

    @Transactional
    Long createProfile(String email, Long snils, Long inn) {
        Profile p = new Profile();
        p.setEmail(email);
        p.setSnils(snils);
        p.setInn(inn);
        p.setPhoneNumber("79001234567");
        p.setNameOnCard("Test User");
        Profile.persist(p);
        return p.getId();
    }

    // ── GET /api/profiles ─────────────────────────────────────────────────────

    @Nested
    @DisplayName("GET /api/profiles")
    class GetAll {

        @Test
        @DisplayName("200 — пустой список если БД пуста")
        void emptyDb_returns200EmptyList() {
            given()
                .header("Authorization", ADMIN)
                .when().get("/api/profiles")
                .then()
                    .statusCode(200)
                    .body("content", hasSize(0));
        }

        @Test
        @DisplayName("200 — возвращает все профили")
        void withData_returnsAllProfiles() {
            createProfile("alice@test.com", 11100000001L, 111000000001L);
            createProfile("bob@test.com",   22200000002L, 222000000002L);

            given()
                .header("Authorization", ADMIN)
                .when().get("/api/profiles")
                .then()
                    .statusCode(200)
                    .body("content", hasSize(greaterThanOrEqualTo(2)));
        }
    }

    // ── GET /api/profiles/{id} ────────────────────────────────────────────────

    @Nested
    @DisplayName("GET /api/profiles/{id}")
    class GetById {

        @Test
        @DisplayName("200 — профиль найден, поля корректны (свой, USER)")
        void found_returns200WithFields() {
            Long id = createProfile("charlie@test.com", 33300000003L, 333000000003L);

            given()
                .header("Authorization", TestTokens.bearer(TestTokens.user(id)))
                .when().get("/api/profiles/" + id)
                .then()
                    .statusCode(200)
                    .body("id",    equalTo(id.intValue()))
                    .body("email", equalTo("charlie@test.com"));
        }

        @Test
        @DisplayName("404 — профиль не найден (ADMIN)")
        void notFound_returns404() {
            given()
                .header("Authorization", ADMIN)
                .when().get("/api/profiles/999999")
                .then()
                    .statusCode(404);
        }
    }

    // ── POST /api/profiles ────────────────────────────────────────────────────

    @Nested
    @DisplayName("POST /api/profiles")
    class Create {

        @Test
        @DisplayName("201 — профиль создан, id и email в ответе")
        void validData_returns201() {
            String json = """
                    {"email":"new@test.com","phoneNumber":"79009998877",
                     "nameOnCard":"New User","snils":44400000004,"inn":444000000004}
                    """;

            given()
                .header("Authorization", ADMIN)
                .contentType("application/json")
                .body(json)
                .when().post("/api/profiles")
                .then()
                    .statusCode(201)
                    .body("id",    notNullValue())
                    .body("email", equalTo("new@test.com"));
        }

        @Test
        @DisplayName("400 — невалидный email")
        void invalidEmail_returns400() {
            String json = """
                    {"email":"not-an-email","snils":55500000005,"inn":555000000005}
                    """;

            given()
                .header("Authorization", ADMIN)
                .contentType("application/json")
                .body(json)
                .when().post("/api/profiles")
                .then()
                    .statusCode(400);
        }

        @Test
        @DisplayName("409 — дублирующий email")
        void duplicateEmail_returns409() {
            createProfile("dup@test.com", 66600000006L, 666000000006L);

            String json = """
                    {"email":"dup@test.com","snils":77700000007,"inn":777000000007}
                    """;

            given()
                .header("Authorization", ADMIN)
                .contentType("application/json")
                .body(json)
                .when().post("/api/profiles")
                .then()
                    .statusCode(409);
        }

        @Test
        @DisplayName("409 — дублирующий СНИЛС")
        void duplicateSnils_returns409() {
            createProfile("original@test.com", 88800000008L, 888000000008L);

            String json = """
                    {"email":"unique@test.com","snils":88800000008,"inn":999000000009}
                    """;

            given()
                .header("Authorization", ADMIN)
                .contentType("application/json")
                .body(json)
                .when().post("/api/profiles")
                .then()
                    .statusCode(409);
        }

        @Test
        @DisplayName("403 — не ADMIN")
        void nonAdmin_returns403() {
            String json = """
                    {"email":"forbidden@test.com","snils":12312312312,"inn":123123123123}
                    """;

            given()
                .header("Authorization", TestTokens.bearer(TestTokens.operator()))
                .contentType("application/json")
                .body(json)
                .when().post("/api/profiles")
                .then()
                    .statusCode(403);
        }
    }

    // ── PUT /api/profiles/{id} ────────────────────────────────────────────────

    @Nested
    @DisplayName("PUT /api/profiles/{id}")
    class Update {

        @Test
        @DisplayName("200 — профиль обновлён (свой, USER)")
        void exists_returns200Updated() {
            Long id = createProfile("old@test.com", 10100000010L, 101000000010L);

            String json = """
                    {"email":"updated@test.com","phoneNumber":"79001111111",
                     "nameOnCard":"Updated","snils":10100000010,"inn":101000000010}
                    """;

            given()
                .header("Authorization", TestTokens.bearer(TestTokens.user(id)))
                .contentType("application/json")
                .body(json)
                .when().put("/api/profiles/" + id)
                .then()
                    .statusCode(200)
                    .body("email", equalTo("updated@test.com"));
        }

        @Test
        @DisplayName("404 — профиль не найден (ADMIN)")
        void notFound_returns404() {
            String json = """
                    {"email":"nobody@test.com","snils":99999999999,"inn":999999999999}
                    """;

            given()
                .header("Authorization", ADMIN)
                .contentType("application/json")
                .body(json)
                .when().put("/api/profiles/999999")
                .then()
                    .statusCode(404);
        }
    }

    // ── DELETE /api/profiles/{id} ─────────────────────────────────────────────

    @Nested
    @DisplayName("DELETE /api/profiles/{id}")
    class Delete {

        @Test
        @DisplayName("204 — профиль удалён (ADMIN)")
        void exists_returns204() {
            Long id = createProfile("todelete@test.com", 20200000020L, 202000000020L);

            given()
                .header("Authorization", ADMIN)
                .when().delete("/api/profiles/" + id)
                .then()
                    .statusCode(204);

            given()
                .header("Authorization", ADMIN)
                .when().get("/api/profiles/" + id)
                .then()
                    .statusCode(404);
        }

        @Test
        @DisplayName("404 — не найден (ADMIN)")
        void notExists_returns404() {
            // B10, находка вне блока (SPEC §9): до этого блока тест ожидал здесь 204 («идемпотентно»),
            // но ProfileServiceImpl.delete (не меняется в B10, tasks.md §2) бросает
            // EntityNotFoundException для не найденного/уже удалённого профиля → 404.
            // Прежнее ожидание (204) противоречило уже существующему коду сервиса.
            given()
                .header("Authorization", ADMIN)
                .when().delete("/api/profiles/999999")
                .then()
                    .statusCode(404);
        }
    }

    // ── /q/health ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Health & Metrics")
    class HealthAndMetrics {

        @Test
        @DisplayName("GET /q/health → 200 UP (публичный путь, без токена)")
        void health_returnsUp() {
            given()
                .when().get("/q/health")
                .then()
                    .statusCode(200)
                    .body("status", equalTo("UP"));
        }

        @Test
        @DisplayName("GET /q/metrics → содержит profile_created_total (публичный путь, без токена)")
        void metrics_exposesProfileCounters() {
            given()
                .when().get("/q/metrics")
                .then()
                    .statusCode(200)
                    .body(containsString("profile_created_total"));
        }
    }

    // ── Безопасность: без токена / чужая роль ─────────────────────────────────

    @Nested
    @DisplayName("Безопасность (B10)")
    class Security {

        @Test
        @DisplayName("Без токена → 401 на чтение и на запись")
        void noToken_returns401() {
            given().when().get("/api/profiles").then().statusCode(401);
            given().contentType("application/json").body("{}")
                    .when().post("/api/profiles").then().statusCode(401);
        }

        @Test
        @DisplayName("Чужой профиль у USER — 403 (не 404)")
        void foreignProfile_returns403NotFound() {
            Long id = createProfile("foreign@test.com", 50500000050L, 505000000050L);

            given()
                .header("Authorization", TestTokens.bearer(TestTokens.user(id + 1)))
                .when().get("/api/profiles/" + id)
                .then()
                    .statusCode(403);
        }
    }

    // ── Миграция B10: profile.user_id ─────────────────────────────────────────

    @Nested
    @DisplayName("Миграция B10: profile.user_id")
    class UserIdColumn {

        @Test
        @DisplayName("Несколько профилей с user_id = NULL допустимы (не нарушают уникальность)")
        void multipleNullUserId_areAllowed() {
            createProfile("u1@test.com", 60600000060L, 606000000060L);
            createProfile("u2@test.com", 61600000061L, 616000000061L);
            // created без userId -> оба NULL; отсутствие исключения уже доказывает, что
            // уникальный индекс idx_profile_user_id не блокирует несколько NULL (PostgreSQL/H2).

            given()
                .header("Authorization", ADMIN)
                .when().get("/api/profiles")
                .then()
                    .statusCode(200)
                    .body("content", hasSize(greaterThanOrEqualTo(2)));
        }

        @Test
        @DisplayName("Дубль непустого user_id невозможен")
        void duplicateNonNullUserId_isRejected() {
            // Каждая вставка — в своей новой транзакции (QuarkusTransaction.requiringNew()), а не
            // в транзакции тестового метода: иначе исключение из второй вставки помечает общую
            // транзакцию rollback-only, и её же попытается закоммитить интерцептор @Transactional
            // (тот же приём, что и в report-service, design.md п. 10).
            long userId = System.nanoTime();

            QuarkusTransaction.requiringNew().run(() -> {
                Profile first = new Profile();
                first.setUserId(userId);
                first.setEmail("first-" + userId + "@test.com");
                Profile.persist(first);
            });

            org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () ->
                    QuarkusTransaction.requiringNew().run(() -> {
                        Profile second = new Profile();
                        second.setUserId(userId);
                        second.setEmail("second-" + userId + "@test.com");
                        Profile.persist(second);
                    }));
        }
    }
}