package com.bank.publicinfo.resource;

import com.bank.publicinfo.entity.ATM;
import com.bank.publicinfo.entity.BankDetails;
import com.bank.publicinfo.entity.Branch;
import com.bank.publicinfo.entity.Certificate;
import com.bank.publicinfo.entity.License;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Матрица доступа public-info (SPEC §2, приёмка B12; design B12, решения 5–7): роль × ресурс × метод.
 *
 * <ul>
 *   <li>Пять справочников (ATM, BankDetails, Branch, Certificate, License): GET — публично, без токена; POST/PUT/DELETE —
 *       401 без токена, 403 для USER, успех для OPERATOR и ADMIN (как до блока).</li>
 *   <li>{@code AuditResource}: все методы, включая GET, — 401 без токена, 403 для USER, 200 для OPERATOR/ADMIN.</li>
 *   <li>{@code /q/**} остаётся открытым при заданном {@code bank.security.public-paths}.</li>
 * </ul>
 *
 * <p>Запросы идут через rest-assured сквозь весь фильтр {@code bank-security-quarkus} с настоящими токенами
 * {@link TestTokens}. Тело в проверках 403 всегда валидное: {@code @Valid} на параметре срабатывает до тела метода,
 * поэтому с невалидным телом USER получил бы 400 раньше, чем {@code requireStaff()} ответил бы 403 — это не
 * проверяется намеренно. Значения с unique-ограничениями (BIK, ИНН, КПП, корр. счёт, телефон) уникальны на каждый
 * вызов, БД не чистится: тесты не мешают друг другу и остальным классам.
 *
 * <p>Тесты 401/403 на мутациях справочников заодно проверяют catch-all {@code GenericExceptionMapper}: если бы он
 * перехватывал отказы безопасности раньше мапперов {@code bank-security-quarkus}, здесь был бы 500, а не 401/403
 * (design B12, решение 8; «Итог» B12).
 */
@QuarkusTest
@DisplayName("public-info — матрица доступа (роль × справочник × метод)")
class PublicInfoAccessMatrixTest {

    private static final String BASE = "/api/public-info";
    private static final AtomicLong SEQ = new AtomicLong(5_000L);

    private static String bearer(String token) {
        return TestTokens.bearer(token);
    }

    private static String userAuth() {
        return bearer(TestTokens.user(1L));
    }

    private static String operatorAuth() {
        return bearer(TestTokens.operator());
    }

    private static String adminAuth() {
        return bearer(TestTokens.admin());
    }

    // ── Фикстуры: созданная запись + что нужно для GET и для валидного PUT ───

    /** @param id существующая запись; @param listQuery query для списочного GET; @param updateBody валидное тело PUT. */
    private record Fixture(long id, String listQuery, String updateBody) {
    }

    private static long next() {
        return SEQ.incrementAndGet();
    }

    private static String branchJson(long n) {
        return "{\"address\":\"ул. Матричная, " + n + "\",\"phoneNumber\":\"7495" + String.format("%07d", n)
                + "\",\"city\":\"Москва\",\"startOfWork\":\"09:00:00\",\"endOfWork\":\"18:00:00\"}";
    }

    private static String bankDetailsJson(long n) {
        return "{\"bik\":" + (100_000_000L + n) + ",\"inn\":" + (7_000_000_000L + n)
                + ",\"kpp\":\"" + String.format("%09d", 100_000_000L + n) + "\""
                + ",\"corAccount\":\"3010" + String.format("%016d", n) + "\""
                + ",\"city\":\"Москва\",\"jointStockCompany\":\"ПАО\",\"name\":\"Матрица-" + n + "\"}";
    }

    private static String atmJson(long branchId, long n) {
        return "{\"address\":\"ул. Банкоматная, " + n + "\",\"allHours\":true,\"branchId\":" + branchId + "}";
    }

    private static String photoJson(long bankDetailsId) {
        return "{\"photo\":\"AQID\",\"bankDetailsId\":" + bankDetailsId + "}";
    }

    private static long newBranchEntity(long n) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Branch b = new Branch();
            b.setAddress("ул. Матричная, " + n);
            b.setPhoneNumber("7495" + String.format("%07d", n));
            b.setCity("Москва");
            b.setStartOfWork(LocalTime.of(9, 0));
            b.setEndOfWork(LocalTime.of(18, 0));
            b.persistAndFlush();
            return b.getId();
        });
    }

    private static long newBankDetailsEntity(long n) {
        return QuarkusTransaction.requiringNew().call(() -> {
            BankDetails d = new BankDetails();
            d.setBik(100_000_000L + n);
            d.setInn(7_000_000_000L + n);
            d.setKpp(String.format("%09d", 100_000_000L + n));
            d.setCorAccount("3010" + String.format("%016d", n));
            d.setCity("Москва");
            d.setJointStockCompany("ПАО");
            d.setName("Матрица-" + n);
            d.persistAndFlush();
            return d.getId();
        });
    }

    private static Fixture branchFixture() {
        long n = next();
        return new Fixture(newBranchEntity(n), "", branchJson(n));
    }

    private static Fixture bankDetailsFixture() {
        long n = next();
        return new Fixture(newBankDetailsEntity(n), "", bankDetailsJson(n));
    }

    private static Fixture atmFixture() {
        long n = next();
        long branchId = newBranchEntity(n);
        long atmId = QuarkusTransaction.requiringNew().call(() -> {
            ATM a = new ATM();
            a.setAddress("ул. Банкоматная, " + n);
            a.setAllHours(true);
            a.setBranch(Branch.<Branch>findById(branchId));
            a.persistAndFlush();
            return a.getId();
        });
        return new Fixture(atmId, "?branchId=" + branchId, atmJson(branchId, n));
    }

    private static Fixture certificateFixture() {
        long n = next();
        long bankId = newBankDetailsEntity(n);
        long id = QuarkusTransaction.requiringNew().call(() -> {
            Certificate c = new Certificate();
            c.setPhoto(new byte[]{1, 2, 3});
            c.setBankDetails(BankDetails.<BankDetails>findById(bankId));
            c.persistAndFlush();
            return c.getId();
        });
        return new Fixture(id, "?bankDetailsId=" + bankId, photoJson(bankId));
    }

    private static Fixture licenseFixture() {
        long n = next();
        long bankId = newBankDetailsEntity(n);
        long id = QuarkusTransaction.requiringNew().call(() -> {
            License l = new License();
            l.setPhoto(new byte[]{1, 2, 3});
            l.setBankDetails(BankDetails.<BankDetails>findById(bankId));
            l.persistAndFlush();
            return l.getId();
        });
        return new Fixture(id, "?bankDetailsId=" + bankId, photoJson(bankId));
    }

    private static long countOf(java.util.concurrent.Callable<Long> count) {
        return QuarkusTransaction.requiringNew().call(count);
    }

    // ── Общая проверка: чтение публично ──────────────────────────────────────

    private void assertPublicRead(String resource, Fixture fx) {
        String path = BASE + "/" + resource;
        // без токена — 200 и на списке, и по id (публичность задана public-paths, а не кодом ресурса)
        given().when().get(path + fx.listQuery()).then().statusCode(200);
        given().when().get(path + "/" + fx.id()).then().statusCode(200);
        // валидный токен на публичном пути аутентифицируется штатно и ничего не ломает
        given().header("Authorization", userAuth()).when().get(path + "/" + fx.id()).then().statusCode(200);
        // битый/просроченный токен на публичном пути не блокирует чтение (фильтр: «клиент с просроченным токеном
        // всё равно должен вызвать публичный путь»)
        given().header("Authorization", bearer(TestTokens.expired(Role.USER)))
                .when().get(path + "/" + fx.id()).then().statusCode(200);
        given().header("Authorization", "Bearer not-a-jwt")
                .when().get(path + "/" + fx.id()).then().statusCode(200);
    }

    // ── Общая проверка: изменения только для staff ───────────────────────────

    private void assertMutationMatrix(String resource, Supplier<Fixture> fixture, Supplier<String> createBody,
                                      LongSupplier count) {
        String path = BASE + "/" + resource;

        // POST: без токена 401, USER 403 (ничего не создано), OPERATOR и ADMIN — 201
        long before = count.getAsLong();
        given().contentType("application/json").body(createBody.get())
                .when().post(path)
                .then().statusCode(401)
                .header("WWW-Authenticate", "Bearer")
                .body("code", equalTo("UNAUTHORIZED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue());
        String userToken = TestTokens.user(1L);
        given().header("Authorization", bearer(userToken)).contentType("application/json").body(createBody.get())
                .when().post(path)
                .then().statusCode(403)
                .body("code", equalTo("ACCESS_DENIED"))
                .body("message", notNullValue())
                .body("timestamp", notNullValue())
                .body(not(containsString(userToken)))
                .body(not(containsString("Bearer")));
        assertThat(count.getAsLong()).as("после 401/403 запись не создана").isEqualTo(before);
        given().header("Authorization", operatorAuth()).contentType("application/json").body(createBody.get())
                .when().post(path).then().statusCode(201);
        given().header("Authorization", adminAuth()).contentType("application/json").body(createBody.get())
                .when().post(path).then().statusCode(201);
        assertThat(count.getAsLong()).as("OPERATOR и ADMIN создали по записи").isEqualTo(before + 2);

        // PUT: без токена 401, USER 403, OPERATOR и ADMIN — 200
        Fixture fx = fixture.get();
        given().contentType("application/json").body(fx.updateBody())
                .when().put(path + "/" + fx.id()).then().statusCode(401);
        given().header("Authorization", userAuth()).contentType("application/json").body(fx.updateBody())
                .when().put(path + "/" + fx.id()).then().statusCode(403).body("code", equalTo("ACCESS_DENIED"));
        given().header("Authorization", operatorAuth()).contentType("application/json").body(fx.updateBody())
                .when().put(path + "/" + fx.id()).then().statusCode(200);
        given().header("Authorization", adminAuth()).contentType("application/json").body(fx.updateBody())
                .when().put(path + "/" + fx.id()).then().statusCode(200);

        // DELETE: без токена 401 и USER 403 — запись цела; OPERATOR и ADMIN удаляют (204)
        Fixture first = fixture.get();
        given().when().delete(path + "/" + first.id()).then().statusCode(401);
        given().header("Authorization", userAuth())
                .when().delete(path + "/" + first.id()).then().statusCode(403).body("code", equalTo("ACCESS_DENIED"));
        given().when().get(path + "/" + first.id()).then().statusCode(200);
        given().header("Authorization", operatorAuth())
                .when().delete(path + "/" + first.id()).then().statusCode(204);
        given().when().get(path + "/" + first.id()).then().statusCode(404);

        Fixture second = fixture.get();
        given().header("Authorization", adminAuth())
                .when().delete(path + "/" + second.id()).then().statusCode(204);
        given().when().get(path + "/" + second.id()).then().statusCode(404);
    }

    // ── По одному блоку на каждый справочник ─────────────────────────────────

    @Test
    @DisplayName("ATM: GET публично; POST/PUT/DELETE — 401 / USER 403 / OPERATOR и ADMIN успешно")
    void atms() {
        assertPublicRead("atms", atmFixture());
        assertMutationMatrix("atms", PublicInfoAccessMatrixTest::atmFixture,
                () -> atmJson(newBranchEntity(next()), next()), () -> countOf(() -> ATM.count()));
    }

    @Test
    @DisplayName("BankDetails: GET публично; POST/PUT/DELETE — 401 / USER 403 / OPERATOR и ADMIN успешно")
    void bankDetails() {
        assertPublicRead("bank-details", bankDetailsFixture());
        assertMutationMatrix("bank-details", PublicInfoAccessMatrixTest::bankDetailsFixture,
                () -> bankDetailsJson(next()), () -> countOf(() -> BankDetails.count()));
    }

    @Test
    @DisplayName("Branch: GET публично; POST/PUT/DELETE — 401 / USER 403 / OPERATOR и ADMIN успешно")
    void branches() {
        assertPublicRead("branches", branchFixture());
        assertMutationMatrix("branches", PublicInfoAccessMatrixTest::branchFixture,
                () -> branchJson(next()), () -> countOf(() -> Branch.count()));
    }

    @Test
    @DisplayName("Certificate: GET публично; POST/PUT/DELETE — 401 / USER 403 / OPERATOR и ADMIN успешно")
    void certificates() {
        assertPublicRead("certificates", certificateFixture());
        assertMutationMatrix("certificates", PublicInfoAccessMatrixTest::certificateFixture,
                () -> photoJson(newBankDetailsEntity(next())), () -> countOf(() -> Certificate.count()));
    }

    @Test
    @DisplayName("License: GET публично; POST/PUT/DELETE — 401 / USER 403 / OPERATOR и ADMIN успешно")
    void licenses() {
        assertPublicRead("licenses", licenseFixture());
        assertMutationMatrix("licenses", PublicInfoAccessMatrixTest::licenseFixture,
                () -> photoJson(newBankDetailsEntity(next())), () -> countOf(() -> License.count()));
    }

    // ── AuditResource: только staff, в том числе GET ─────────────────────────

    @Test
    @DisplayName("AuditResource: без токена 401, USER 403, OPERATOR и ADMIN 200 — на каждом GET")
    void audits_staffOnly() {
        String audits = BASE + "/audits";
        String[] urls = {
                audits,
                audits + "?page=0&size=5",
                audits + "/by-entity-json?json=xyz_not_found",
        };
        for (String url : urls) {
            given().when().get(url).then().statusCode(401)
                    .header("WWW-Authenticate", "Bearer").body("code", equalTo("UNAUTHORIZED"));
            given().header("Authorization", userAuth()).when().get(url).then().statusCode(403)
                    .body("code", equalTo("ACCESS_DENIED"));
            given().header("Authorization", operatorAuth()).when().get(url).then().statusCode(200);
            given().header("Authorization", adminAuth()).when().get(url).then().statusCode(200);
        }
    }

    @Test
    @DisplayName("AuditResource: /{id} и /by-entity-type — 401 / USER 403 до проверки параметров / staff доходит до сервиса")
    void audits_byIdAndByType_staffOnly() {
        String byId = BASE + "/audits/999999";
        given().when().get(byId).then().statusCode(401);
        given().header("Authorization", userAuth()).when().get(byId).then().statusCode(403);
        given().header("Authorization", operatorAuth()).when().get(byId).then().statusCode(404);
        given().header("Authorization", adminAuth()).when().get(byId).then().statusCode(404);

        // USER без обязательного параметра получает 403, а не 400: проверка прав — первой строкой метода
        String byType = BASE + "/audits/by-entity-type";
        given().when().get(byType).then().statusCode(401);
        given().header("Authorization", userAuth()).when().get(byType).then().statusCode(403);
        given().header("Authorization", operatorAuth()).when().get(byType).then().statusCode(400);
        given().header("Authorization", adminAuth()).queryParam("type", "NonExistentType")
                .when().get(byType).then().statusCode(404);
    }

    // ── /q/** остаётся открытым при заданном public-paths ────────────────────

    @Test
    @DisplayName("/q/health без токена доступен при заданном bank.security.public-paths")
    void quarkusEndpoints_stayOpen() {
        given().when().get("/q/health").then().statusCode(200);
    }

    // ── Прочее: публичность не распространяется на соседние пути ─────────────

    @Test
    @DisplayName("Публичность GET не распространяется на мутации того же префикса и на AuditResource")
    void publicGet_doesNotLeakToMutationsOrAudit() {
        // тот же путь, другой метод — защищён (голый шаблон без «GET:» открыл бы и это)
        given().contentType("application/json").body("{}").when().post(BASE + "/branches")
                .then().statusCode(401);
        given().when().delete(BASE + "/atms/1").then().statusCode(401);
        given().contentType("application/json").body("{}").when().put(BASE + "/bank-details/1")
                .then().statusCode(401);
        // соседний ресурс того же модуля — не публичный
        given().when().get(BASE + "/audits").then().statusCode(401);
    }
}


