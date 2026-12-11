package com.bank.publicinfo.resource;

import com.bank.publicinfo.dto.BranchDto;
import com.bank.publicinfo.service.BranchService;
import com.bank.security.testing.TestTokens;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Требование B12 «Ошибки безопасности не превращаются в 500 в public-info-quarkus» (spec_B12, design B12, решение 8):
 * catch-all {@code GenericExceptionMapper} не должен перехватывать {@code UnauthorizedException} и
 * {@code AccessDeniedException} раньше мапперов {@code bank-security-quarkus}, а на все остальные ошибки отвечает
 * по-прежнему — 500 без стектрейса.
 *
 * <p>Это и есть эксперимент п. 5 чек-листа B12 (результат B11 в исходниках отсутствует). Сервис справочника подменён
 * так, что <b>любое</b> обращение к нему даёт непредвиденную ошибку: если бы отказ безопасности перехватывался
 * catch-all-ом (или проверка роли не срабатывала до сервиса), здесь был бы 500 «Internal server error», а не 401/403.
 * Красный первый тест означает «перехватывает первым» — правка в «Итоге» B12; зелёный — «безопасно как есть».
 */
@QuarkusTest
@DisplayName("public-info — GenericExceptionMapper после B12 (эксперимент п. 5)")
class GenericExceptionMapperRegressionTest {

    private static final String BRANCHES = "/api/public-info/branches";
    private static final String VALID_BRANCH = "{\"address\":\"ул. Проверочная, 1\",\"phoneNumber\":\"74950009999\","
            + "\"city\":\"Москва\",\"startOfWork\":\"09:00:00\",\"endOfWork\":\"18:00:00\"}";

    @InjectMock
    BranchService branchService;

    @Test
    @DisplayName("Отказы безопасности — 401/403 с телом §4.2, а не 500; сервис справочника до них не доходит")
    void securityRejections_areNotInternalErrors() {
        // любой вызов сервиса — непредвиденная ошибка; значит, 500 здесь = отказ безопасности перехвачен catch-all-ом
        when(branchService.create(any())).thenThrow(new RuntimeException("service-must-not-be-reached"));

        given().contentType("application/json").body(VALID_BRANCH)
                .when().post(BRANCHES)
                .then().statusCode(401)
                .body("code", equalTo("UNAUTHORIZED"))
                .body("timestamp", notNullValue())
                .body(not(containsString("Internal server error")))
                .body(not(containsString("service-must-not-be-reached")));

        given().header("Authorization", TestTokens.bearer(TestTokens.user(1L)))
                .contentType("application/json").body(VALID_BRANCH)
                .when().post(BRANCHES)
                .then().statusCode(403)
                .body("code", equalTo("ACCESS_DENIED"))
                .body("timestamp", notNullValue())
                .body(not(containsString("Internal server error")))
                .body(not(containsString("service-must-not-be-reached")));

        verify(branchService, never()).create(any());
    }

    @Test
    @DisplayName("Непредвиденная ошибка, не связанная с безопасностью — по-прежнему 500 INTERNAL_ERROR без стектрейса")
    void unexpectedError_staysInternalError_withoutStackTrace() {
        when(branchService.getById(anyLong())).thenThrow(new RuntimeException("boom-unexpected"));

        // GET справочника публичен: токен не нужен, ошибка возникает уже внутри сервиса
        given().when().get(BRANCHES + "/1")
                .then().statusCode(500)
                .body("errorCode", equalTo("INTERNAL_ERROR"))
                .body("message", startsWith("Internal server error"))
                .body("timestamp", notNullValue())
                .body(not(containsString("\tat ")))
                .body(not(containsString("Caused by")))
                .body(not(containsString("java.lang.RuntimeException")))
                .body(not(containsString("com.bank.")));
    }

    @Test
    @DisplayName("Для персонала мутация доходит до сервиса: непредвиденная ошибка сервиса даёт 500, а не 403")
    void staff_reachesService_soServiceErrorIsInternalError() {
        when(branchService.create(any(BranchDto.class))).thenThrow(new RuntimeException("boom-unexpected"));

        given().header("Authorization", TestTokens.bearer(TestTokens.operator()))
                .contentType("application/json").body(VALID_BRANCH)
                .when().post(BRANCHES)
                .then().statusCode(500)
                .body("errorCode", equalTo("INTERNAL_ERROR"));
    }
}


