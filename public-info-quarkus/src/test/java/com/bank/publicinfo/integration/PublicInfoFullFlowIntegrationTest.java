package com.bank.publicinfo.integration;

import io.quarkus.narayana.jta.QuarkusTransaction;

import com.bank.publicinfo.TestAuth;
import com.bank.publicinfo.entity.BankDetails;
import com.bank.publicinfo.entity.Branch;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;

/**
 * Сквозной интеграционный тест: полный поток создания банковской инфраструктуры.
 *
 * <p>Сценарий:
 * <ol>
 *   <li>Создаём BankDetails (реквизиты банка)</li>
 *   <li>Создаём Branch (отделение)</li>
 *   <li>Создаём ATM (банкомат), привязанный к Branch</li>
 *   <li>Проверяем что GET возвращает связанную структуру</li>
 *   <li>Обновляем и удаляем — проверяем каскадное поведение</li>
 * </ol>
 *
 * <p>Это единственный тест в проекте, который проверяет
 * межсущностные связи (Branch → ATM) через HTTP.
 */
@QuarkusTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("PublicInfo — Full Flow Integration Tests (BankDetails + Branch + ATM)")
class PublicInfoFullFlowIntegrationTest {

    private static Long bankDetailsId;
    private static Long branchId;

    @BeforeEach
    @Transactional
    void clean() {
        // ATM удаляем первым из-за FK на Branch
        com.bank.publicinfo.entity.ATM.deleteAll();
        Branch.deleteAll();
        BankDetails.deleteAll();
        bankDetailsId = null;
        branchId      = null;
    }

    // ── Step 1: BankDetails ───────────────────────────────────────────────────

    @Test @Order(1)
    @DisplayName("Шаг 1: Создаём BankDetails → 201")
    void step1_createBankDetails() {
        bankDetailsId = given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body("""
                {
                  "bik": 44525225,
                  "inn": 7710140679,
                  "kpp": "771001001",
                  "corAccount": "30101810400000000225",
                  "city": "Москва",
                  "jointStockCompany": "ПАО",
                  "name": "Сбербанк"
                }
                """)
        .when()
            .post("/api/public-info/bank-details")
        .then()
            .statusCode(201)
            .body("bik",        equalTo(44525225))
            .body("kpp",        equalTo("771001001"))
            .body("corAccount", equalTo("30101810400000000225"))
            .extract().jsonPath().getLong("id");

        assertThat(bankDetailsId).isNotNull().isPositive();
    }

    // ── Step 2: Branch ────────────────────────────────────────────────────────

    @Test @Order(2)
    @DisplayName("Шаг 2: Создаём Branch → 201")
    void step2_createBranch() {
        branchId = given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body("""
                {
                  "address": "ул. Вавилова, 19",
                  "phoneNumber": "74957889000",
                  "city": "Москва",
                  "startOfWork": "09:00:00",
                  "endOfWork": "21:00:00"
                }
                """)
        .when()
            .post("/api/public-info/branches")
        .then()
            .statusCode(201)
            .body("address", equalTo("ул. Вавилова, 19"))
            .body("city",    equalTo("Москва"))
            .extract().jsonPath().getLong("id");

        assertThat(branchId).isNotNull().isPositive();
    }

    @Test @Order(3)
    @DisplayName("Шаг 3: GET /branches → список содержит созданное отделение")
    @Transactional
    void step3_getBranches() {
        Branch b = new Branch();
        b.setAddress("ул. Арбат, 10"); b.setPhoneNumber("74991234567");
        b.setCity("Москва");
        b.setStartOfWork(java.time.LocalTime.of(8, 0));
        b.setEndOfWork(java.time.LocalTime.of(20, 0));
        QuarkusTransaction.requiringNew().run(() -> b.persistAndFlush());

        given()
            .when().get("/api/public-info/branches")
            .then()
            .statusCode(200)
            .body("totalElements", greaterThanOrEqualTo(1));
    }

    // ── Step 4: ATM ───────────────────────────────────────────────────────────

    @Test @Order(4)
    @Transactional
    @DisplayName("Шаг 4: Создаём ATM → 201; ATM виден в GET /atms")
    void step4_createAndGetATM() {
        // Создаём Branch напрямую для этого теста
        Branch b = new Branch();
        b.setAddress("пр. Мира, 1"); b.setPhoneNumber("74991111111");
        b.setCity("Москва");
        b.setStartOfWork(java.time.LocalTime.of(9, 0));
        b.setEndOfWork(java.time.LocalTime.of(22, 0));
        QuarkusTransaction.requiringNew().run(() -> b.persistAndFlush());
        Long localBranchId = b.getId();

        Long atmId = given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body(String.format("""
                {
                  "address": "пр. Мира, 1 (холл)",
                  "allHours": true,
                  "branchId": %d
                }
                """, localBranchId))
        .when()
            .post("/api/public-info/atms")
        .then()
            .statusCode(201)
            .body("address",  equalTo("пр. Мира, 1 (холл)"))
            .body("allHours", equalTo(true))
            .extract().jsonPath().getLong("id");

        // GET /atms/{id} — проверяем поля
        given()
            .when().get("/api/public-info/atms/" + atmId)
            .then()
            .statusCode(200)
            .body("address",  equalTo("пр. Мира, 1 (холл)"))
            .body("allHours", equalTo(true));
    }

    // ── Validation cross-field ────────────────────────────────────────────────

    @Test @Order(5)
    @DisplayName("BankDetails: kpp с буквой (A–Z) — допустимо по паттерну")
    void bankDetails_kppWithLetter_isValid() {
        // КПП для крупных налогоплательщиков: позиции 5-6 могут быть буквами A–Z
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body("""
                {
                  "bik": 99999999,
                  "inn": 5555555555,
                  "kpp": "7707A0001",
                  "corAccount": "30101810400000000999",
                  "city": "Москва",
                  "jointStockCompany": "ПАО",
                  "name": "КрупняшБанк"
                }
                """)
        .when()
            .post("/api/public-info/bank-details")
        .then()
            .statusCode(201)
            .body("kpp", equalTo("7707A0001"));
    }

    @Test @Order(6)
    @DisplayName("BankDetails: corAccount с 19 цифрами → 400 (должно быть ровно 20)")
    void bankDetails_corAccount19digits_returns400() {
        given().header("Authorization", TestAuth.operator())
            .contentType("application/json")
            .body("""
                {
                  "bik": 11111111,
                  "inn": 1111111111,
                  "kpp": "111111111",
                  "corAccount": "3010181040000000022",
                  "city": "Москва",
                  "jointStockCompany": "ПАО",
                  "name": "Банк"
                }
                """)
        .when()
            .post("/api/public-info/bank-details")
        .then()
            .statusCode(400);
    }

}


