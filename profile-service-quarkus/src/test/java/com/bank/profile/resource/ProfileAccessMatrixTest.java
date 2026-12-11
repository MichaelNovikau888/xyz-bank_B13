package com.bank.profile.resource;

import com.bank.profile.entity.Profile;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

/**
 * Матрица доступа profile-service (SPEC §2, приёмка B10): роль × ресурс (образец — матрицы
 * B6/B7/B8 в payment-api/account). Запросы идут через rest-assured сквозь весь фильтр
 * {@code bank-security-quarkus} с настоящими токенами {@link TestTokens}.
 *
 * <p>У каждого теста свой профиль (создаётся в {@link #setUp()}), поэтому тесты не мешают друг
 * другу. {@code typ ≠ access → 401} не продублировано здесь: {@code TestTokens} такой токен не
 * выпускает, правило проверено в {@code JwtVerifierTest} ядра (тот же принцип, что и в
 * {@code PaymentAccessMatrixTest}).
 *
 * <p>profile-service не регистрирует свой {@code StaffAccessAuditor} (B10 не включает его в объём
 * блока — ни tasks.md, ни design.md его не требуют), поэтому аудит персонала идёт через
 * {@code LoggingStaffAccessAuditor} по умолчанию (INFO-лог {@code STAFF_ACCESS}), а не в outbox;
 * проверяется перехватом {@code java.util.logging}, как в {@code BankAccessTest}.
 */
@QuarkusTest
@DisplayName("profile-service — матрица доступа (роль × ресурс)")
class ProfileAccessMatrixTest {

    private Long profileId;

    @BeforeEach
    @Transactional
    void setUp() {
        Profile p = new Profile();
        p.setEmail("matrix-" + System.nanoTime() + "@example.com");
        p.setPhoneNumber("+79000000001");
        Profile.persist(p);
        profileId = p.getId();
    }

    private static String bearer(String token) {
        return TestTokens.bearer(token);
    }

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 на чтение и на запись")
    void noToken_401() {
        given().when().get("/api/profiles").then().statusCode(401);
        given().when().get("/api/profiles/" + profileId).then().statusCode(401);
        given().contentType("application/json").body("{}")
                .when().post("/api/profiles").then().statusCode(401);
    }

    @Test
    @DisplayName("Просроченный токен → 401")
    void expiredToken_401() {
        given().header("Authorization", bearer(TestTokens.expired(Role.USER)))
                .when().get("/api/profiles/" + profileId)
                .then().statusCode(401);
    }

    @Test
    @DisplayName("Токен с чужой подписью → 401")
    void foreignSignature_401() {
        given().header("Authorization", bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)))
                .when().get("/api/profiles")
                .then().statusCode(401);
    }

    // ── GET /api/profiles (список) — только персонал ──────────────────────────

    @Test
    @DisplayName("GET /api/profiles — USER → 403, OPERATOR/ADMIN → 200")
    void getAll_staffOnly() {
        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .when().get("/api/profiles").then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.operator()))
                .when().get("/api/profiles").then().statusCode(200);
        given().header("Authorization", bearer(TestTokens.admin()))
                .when().get("/api/profiles").then().statusCode(200);
    }

    // ── GET /api/profiles/{id} — свой или персонал ────────────────────────────

    @Test
    @DisplayName("GET /api/profiles/{id} — свой USER → 200, чужой USER → 403")
    void getById_selfOrForeign() {
        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .when().get("/api/profiles/" + profileId)
                .then().statusCode(200).body("id", equalTo(profileId.intValue()));

        given().header("Authorization", bearer(TestTokens.user(profileId + 1)))
                .when().get("/api/profiles/" + profileId)
                .then().statusCode(403);
    }

    @Test
    @DisplayName("GET /api/profiles/{id} — OPERATOR/ADMIN видят любой профиль и аудируются")
    void getById_staffSeesAnyProfile_andIsAudited() {
        Logger logger = Logger.getLogger("com.bank.security.StaffAccess");
        List<String> messages = new ArrayList<>();
        Handler handler = new Handler() {
            @Override public void publish(LogRecord record) { messages.add(new java.util.logging.SimpleFormatter().formatMessage(record)); }
            @Override public void flush() { }
            @Override public void close() { }
        };
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(handler);
        try {
            given().header("Authorization", bearer(TestTokens.operator()))
                    .when().get("/api/profiles/" + profileId)
                    .then().statusCode(200);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }
        String logged = String.join(" ", messages);
        assertThat(logged).contains("STAFF_ACCESS");
        assertThat(logged).contains(String.valueOf(profileId));
    }

    // ── POST /api/profiles — только ADMIN ─────────────────────────────────────

    @Test
    @DisplayName("POST /api/profiles — USER/OPERATOR → 403, ADMIN → 201")
    void create_adminOnly() {
        String json = "{\"email\":\"new-" + System.nanoTime() + "@example.com\"}";

        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .contentType("application/json").body(json)
                .when().post("/api/profiles").then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.operator()))
                .contentType("application/json").body(json)
                .when().post("/api/profiles").then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.admin()))
                .contentType("application/json").body(json)
                .when().post("/api/profiles").then().statusCode(201);
    }

    // ── PUT /api/profiles/{id} — свой USER или ADMIN; OPERATOR → 403 ──────────

    @Test
    @DisplayName("PUT /api/profiles/{id} — свой USER → 200, чужой USER → 403, OPERATOR → 403, ADMIN → 200")
    void update_selfUserOrAdmin() {
        String json = "{\"email\":\"upd-" + System.nanoTime() + "@example.com\"}";

        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .contentType("application/json").body(json)
                .when().put("/api/profiles/" + profileId).then().statusCode(200);

        given().header("Authorization", bearer(TestTokens.user(profileId + 1)))
                .contentType("application/json").body(json)
                .when().put("/api/profiles/" + profileId).then().statusCode(403);

        given().header("Authorization", bearer(TestTokens.operator()))
                .contentType("application/json").body(json)
                .when().put("/api/profiles/" + profileId).then().statusCode(403);

        given().header("Authorization", bearer(TestTokens.admin()))
                .contentType("application/json").body(json)
                .when().put("/api/profiles/" + profileId).then().statusCode(200);
    }

    // ── DELETE /{id} и POST /{id}/restore — только ADMIN ──────────────────────

    @Test
    @DisplayName("DELETE /api/profiles/{id} — USER/OPERATOR → 403, ADMIN → 204")
    void delete_adminOnly() {
        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .when().delete("/api/profiles/" + profileId).then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.operator()))
                .when().delete("/api/profiles/" + profileId).then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.admin()))
                .when().delete("/api/profiles/" + profileId).then().statusCode(204);
    }

    @Test
    @DisplayName("POST /api/profiles/{id}/restore — USER/OPERATOR → 403, ADMIN → 200")
    void restore_adminOnly() {
        given().header("Authorization", bearer(TestTokens.admin()))
                .when().delete("/api/profiles/" + profileId).then().statusCode(204);

        given().header("Authorization", bearer(TestTokens.user(profileId)))
                .when().post("/api/profiles/" + profileId + "/restore").then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.operator()))
                .when().post("/api/profiles/" + profileId + "/restore").then().statusCode(403);
        given().header("Authorization", bearer(TestTokens.admin()))
                .when().post("/api/profiles/" + profileId + "/restore").then().statusCode(200);
    }
}