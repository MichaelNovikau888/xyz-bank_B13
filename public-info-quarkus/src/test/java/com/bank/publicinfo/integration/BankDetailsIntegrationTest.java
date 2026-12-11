package com.bank.publicinfo.integration;

import io.quarkus.narayana.jta.QuarkusTransaction;

import com.bank.publicinfo.TestAuth;
import com.bank.publicinfo.entity.BankDetails;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.*;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * Интеграционные тесты BankDetails: HTTP → Service → Repository → H2.
 *
 * <p>Проверяет полный вертикальный срез:
 * REST-запрос → валидация → сервис → маппинг → Hibernate → H2.
 * CDI-контейнер реальный (no mocks), БД — H2 in-memory.
 *
 * <p>Тест покрывает:
 * <ul>
 *   <li>CRUD цикл: POST → GET → PUT → DELETE</li>
 *   <li>Валидацию полей: kpp (9 символов), corAccount (20 цифр)</li>
 *   <li>Уникальность BIK (409 Conflict)</li>
 *   <li>Пагинацию GET /bank-details</li>
 *   <li>404 для несуществующих ресурсов</li>
 * </ul>
 */
@QuarkusTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("BankDetails — Full Integration Tests (HTTP + H2)")
class BankDetailsIntegrationTest {

    private static final String BASE_URL = "/api/public-info/bank-details";

    // Тестовые данные — корректные значения всех полей
    private static final long   BIK     = 44525225L;
    private static final long   INN     = 7710140679L;
    private static final String KPP     = "771001001";           // 9 цифр
    private static final String COR     = "30101810400000000225"; // 20 цифр
    private static final String CITY    = "Москва";
    private static final String JSC     = "ПАО";
    private static final String NAME    = "Сбербанк";

    @BeforeEach
    @Transactional
    void clean() {
        BankDetails.deleteAll();
    }

    // ── POST ──────────────────────────────────────────────────────────────────

    @Test @Order(1)
    @DisplayName("POST → 201: сущность создаётся, возвращает id и все поля")
    void create_validPayload_returns201WithFields() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, KPP, COR, CITY, JSC, NAME))
        .when()
            .post(BASE_URL)
        .then()
            .statusCode(201)
            .body("id",           notNullValue())
            .body("bik",          equalTo((int) BIK))
            .body("kpp",          equalTo(KPP))
            .body("corAccount",   equalTo(COR))
            .body("city",         equalTo(CITY))
            .body("name",         equalTo(NAME));
    }

    @Test @Order(2)
    @DisplayName("POST → 409: дублирующийся BIK возвращает Conflict")
    void create_duplicateBik_returns409() {
        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(json(BIK, INN, KPP, COR, CITY, JSC, NAME))
               .when().post(BASE_URL).then().statusCode(201);

        // Тот же BIK — другие поля
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, 9876543210L, "987654321", "30101810400000000593",
                       "Санкт-Петербург", "ОАО", "ВТБ"))
        .when()
            .post(BASE_URL)
        .then()
            .statusCode(409);
    }

    @Test @Order(3)
    @DisplayName("POST → 400: kpp не 9 символов")
    void create_invalidKpp_returns400() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, "123",   // слишком короткий
                       COR, CITY, JSC, NAME))
        .when()
            .post(BASE_URL)
        .then()
            .statusCode(400);
    }

    @Test @Order(4)
    @DisplayName("POST → 400: corAccount не 20 цифр")
    void create_invalidCorAccount_returns400() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, KPP,
                       "12345",            // слишком короткий
                       CITY, JSC, NAME))
        .when()
            .post(BASE_URL)
        .then()
            .statusCode(400);
    }

    @Test @Order(5)
    @DisplayName("POST → 400: corAccount содержит буквы (не цифры)")
    void create_corAccountWithLetters_returns400() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, KPP,
                       "3010181040000000ABCD",  // буквы вместо цифр
                       CITY, JSC, NAME))
        .when()
            .post(BASE_URL)
        .then()
            .statusCode(400);
    }

    // ── GET ───────────────────────────────────────────────────────────────────

    @Test @Order(6)
    @DisplayName("GET /bank-details → 200: пустой список при пустой БД")
    void getAll_emptyDb_returns200Empty() {
        given()
            .when().get(BASE_URL)
            .then()
            .statusCode(200)
            .body("totalElements", equalTo(0))
            .body("content",       hasSize(0));
    }

    @Test @Order(7)
    @Transactional
    @DisplayName("GET /bank-details → 200: возвращает все записи с пагинацией")
    void getAll_withData_returnsPaged() {
        persist(BIK,       INN,        KPP,        COR,  CITY, JSC, NAME);
        persist(44525226L, 7736207543L, "773601001",
                "30101810200000000593", "СПб", "ОАО", "ВТБ");

        given()
            .when().get(BASE_URL + "?page=0&size=10")
            .then()
            .statusCode(200)
            .body("totalElements", equalTo(2))
            .body("content",       hasSize(2));
    }

    @Test @Order(8)
    @Transactional
    @DisplayName("GET /bank-details/{id} → 200: все поля корректны")
    void getById_exists_returns200() {
        persist(BIK, INN, KPP, COR, CITY, JSC, NAME);
        Long id = BankDetails.findByBik(BIK).getId();

        given()
            .when().get(BASE_URL + "/" + id)
            .then()
            .statusCode(200)
            .body("id",          equalTo(id.intValue()))
            .body("bik",         equalTo((int) BIK))
            .body("kpp",         equalTo(KPP))
            .body("corAccount",  equalTo(COR))
            .body("city",        equalTo(CITY));
    }

    @Test @Order(9)
    @DisplayName("GET /bank-details/{id} → 404: несуществующий id")
    void getById_notFound_returns404() {
        given()
            .when().get(BASE_URL + "/999999")
            .then()
            .statusCode(404);
    }

    // ── PUT ───────────────────────────────────────────────────────────────────

    @Test @Order(10)
    @Transactional
    @DisplayName("PUT /bank-details/{id} → 200: город обновляется")
    void update_validPayload_updatesCity() {
        persist(BIK, INN, KPP, COR, CITY, JSC, NAME);
        Long id = BankDetails.findByBik(BIK).getId();

        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, KPP, COR, "Санкт-Петербург", JSC, NAME))
        .when()
            .put(BASE_URL + "/" + id)
        .then()
            .statusCode(200)
            .body("city", equalTo("Санкт-Петербург"));
    }

    @Test @Order(11)
    @DisplayName("PUT /bank-details/{id} → 404: несуществующий id")
    void update_notFound_returns404() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(json(BIK, INN, KPP, COR, CITY, JSC, NAME))
        .when()
            .put(BASE_URL + "/999999")
        .then()
            .statusCode(404);
    }

    // ── DELETE ────────────────────────────────────────────────────────────────

    @Test @Order(12)
    @Transactional
    @DisplayName("DELETE /bank-details/{id} → 204: запись удаляется")
    void delete_exists_returns204() {
        persist(BIK, INN, KPP, COR, CITY, JSC, NAME);
        Long id = BankDetails.findByBik(BIK).getId();

        given().header("Authorization", TestAuth.operator())
            .when().delete(BASE_URL + "/" + id)
            .then()
            .statusCode(204);

        given()
            .when().get(BASE_URL + "/" + id)
            .then()
            .statusCode(404);
    }

    @Test @Order(13)
    @DisplayName("DELETE /bank-details/{id} → 404: несуществующий id")
    void delete_notFound_returns404() {
        given().header("Authorization", TestAuth.operator())
            .when().delete(BASE_URL + "/999999")
            .then()
            .statusCode(404);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    @Transactional
    void persist(long bik, long inn, String kpp, String corAccount,
                 String city, String jsc, String name) {
        BankDetails b = new BankDetails();
        b.setBik(bik); b.setInn(inn); b.setKpp(kpp); b.setCorAccount(corAccount);
        b.setCity(city); b.setJointStockCompany(jsc); b.setName(name);
        QuarkusTransaction.requiringNew().run(() -> b.persistAndFlush());
    }

    private String json(long bik, long inn, String kpp, String corAccount,
                        String city, String jsc, String name) {
        return String.format(
            "{\"bik\":%d,\"inn\":%d,\"kpp\":\"%s\",\"corAccount\":\"%s\"," +
            "\"city\":\"%s\",\"jointStockCompany\":\"%s\",\"name\":\"%s\"}",
            bik, inn, kpp, corAccount, city, jsc, name);
    }
}


