package com.bank.publicinfo.resource;

import io.quarkus.narayana.jta.QuarkusTransaction;

import com.bank.publicinfo.TestAuth;
import com.bank.publicinfo.entity.BankDetails;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.*;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * Интеграционные тесты BankDetailsResource.
 * Поднимается полный @QuarkusTest-контекст с H2 (профиль %test).
 * Kafka-каналы → smallrye-in-memory.
 *
 * kpp и corAccount — String (исправлено в release-0.3.0.0).
 */
@QuarkusTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BankDetailsResourceTest {

    // ── helpers ───────────────────────────────────────────────────────────────

    @BeforeEach
    @Transactional
    void cleanDb() {
        BankDetails.deleteAll();
    }

    /**
     * kpp — String (9 символов), corAccount — String (20 цифр).
     */
    private void persistBank(long bik, long inn, String kpp, String corAccount,
                              String city, String jsc, String name) {
        BankDetails b = new BankDetails();
        b.setBik(bik);
        b.setInn(inn);
        b.setKpp(kpp);
        b.setCorAccount(corAccount);
        b.setCity(city);
        b.setJointStockCompany(jsc);
        b.setName(name);
        QuarkusTransaction.requiringNew().run(() -> b.persistAndFlush());
    }

    private String bankJson(long bik, long inn, String kpp, String corAccount,
                             String city, String jsc, String name) {
        return String.format(
            "{\"bik\":%d,\"inn\":%d,\"kpp\":\"%s\",\"corAccount\":\"%s\"," +
            "\"city\":\"%s\",\"jointStockCompany\":\"%s\",\"name\":\"%s\"}",
            bik, inn, kpp, corAccount, city, jsc, name);
    }

    // Стандартные тестовые значения
    private static final long   BIK_1  = 44525225L;
    private static final long   INN_1  = 7710140679L;
    private static final String KPP_1  = "771001001";          // 9 цифр
    private static final String COR_1  = "30101810400000000225"; // 20 цифр
    private static final String CITY_1 = "Москва";
    private static final String JSC_1  = "ПАО";
    private static final String NAME_1 = "Сбербанк";

    private static final long   BIK_2  = 44525226L;
    private static final long   INN_2  = 7736207543L;
    private static final String KPP_2  = "773601001";
    private static final String COR_2  = "30101810200000000593";
    private static final String CITY_2 = "Санкт-Петербург";
    private static final String JSC_2  = "ОАО";
    private static final String NAME_2 = "ВТБ";

    // ── GET /api/public-info/bank-details ─────────────────────────────────────

    @Test @Order(1)
    @DisplayName("GET /bank-details → 200 пустой список")
    void getAll_empty_returns200() {
        given().when().get("/api/public-info/bank-details")
               .then().statusCode(200)
               .body("totalElements", equalTo(0))
               .body("content", hasSize(0));
    }

    @Test @Order(2)
    @Transactional
    @DisplayName("GET /bank-details → возвращает все записи с пагинацией")
    void getAll_withData_returnsPaged() {
        persistBank(BIK_1, INN_1, KPP_1, COR_1, CITY_1, JSC_1, NAME_1);
        persistBank(BIK_2, INN_2, KPP_2, COR_2, CITY_2, JSC_2, NAME_2);

        given().when().get("/api/public-info/bank-details")
               .then().statusCode(200)
               .body("totalElements", equalTo(2))
               .body("content", hasSize(2));
    }

    @Test @Order(3)
    @DisplayName("POST /bank-details → 201 создаёт запись")
    void create_validDto_returns201() {
        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(bankJson(BIK_1, INN_1, KPP_1, COR_1, CITY_1, JSC_1, NAME_1))
               .when().post("/api/public-info/bank-details")
               .then().statusCode(201)
               .body("bik", equalTo((int) BIK_1))
               .body("kpp", equalTo(KPP_1))
               .body("corAccount", equalTo(COR_1));
    }

    @Test @Order(4)
    @DisplayName("POST /bank-details → 409 при дублирующемся BIK")
    void create_duplicateBik_returns409() {
        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(bankJson(BIK_1, INN_1, KPP_1, COR_1, CITY_1, JSC_1, NAME_1))
               .when().post("/api/public-info/bank-details")
               .then().statusCode(201);

        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(bankJson(BIK_1, INN_2, KPP_2, COR_2, CITY_2, JSC_2, NAME_2))
               .when().post("/api/public-info/bank-details")
               .then().statusCode(409);
    }

    @Test @Order(5)
    @DisplayName("POST /bank-details → 400 при невалидном corAccount (не 20 цифр)")
    void create_invalidCorAccount_returns400() {
        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(bankJson(BIK_2, INN_2, KPP_2, "12345", CITY_2, JSC_2, NAME_2))
               .when().post("/api/public-info/bank-details")
               .then().statusCode(400);
    }

    @Test @Order(6)
    @DisplayName("POST /bank-details → 400 при невалидном kpp (не 9 символов)")
    void create_invalidKpp_returns400() {
        given().header("Authorization", TestAuth.operator()).contentType("application/json")
               .body(bankJson(BIK_2, INN_2, "123", COR_2, CITY_2, JSC_2, NAME_2))
               .when().post("/api/public-info/bank-details")
               .then().statusCode(400);
    }

    @Test @Order(7)
    @Transactional
    @DisplayName("GET /bank-details/{id} → 200 с корректными полями")
    void getById_exists_returns200() {
        persistBank(BIK_1, INN_1, KPP_1, COR_1, CITY_1, JSC_1, NAME_1);
        Long id = BankDetails.<BankDetails>find("bik", BIK_1).firstResult().getId();

        given().when().get("/api/public-info/bank-details/" + id)
               .then().statusCode(200)
               .body("kpp", equalTo(KPP_1))
               .body("corAccount", equalTo(COR_1));
    }

    @Test @Order(8)
    @DisplayName("GET /bank-details/{id} → 404 для несуществующего")
    void getById_notFound_returns404() {
        given().when().get("/api/public-info/bank-details/999999")
               .then().statusCode(404);
    }
}


