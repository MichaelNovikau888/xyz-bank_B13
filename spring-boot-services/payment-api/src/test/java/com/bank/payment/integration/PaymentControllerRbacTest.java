package com.bank.payment.integration;

import com.bank.payment.dto.CreatePaymentRequest;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.repository.PaymentRepository;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Интеграционные тесты RBAC для GET /api/v1/payments (список всех платежей — только персонал).
 *
 * <p>Покрываемые сценарии:
 * <ol>
 *   <li>Токен ADMIN    → 200 OK</li>
 *   <li>Токен OPERATOR → 200 OK</li>
 *   <li>Токен USER (клиент) → 403 Forbidden</li>
 *   <li>Запрос без Authorization header → 401 Unauthorized</li>
 *   <li>Просроченный токен ADMIN → 401 Unauthorized</li>
 *   <li>ADMIN + пагинация → 200 OK, page/size учитываются</li>
 * </ol>
 *
 * <p>Инфраструктура: PostgreSQL + Kafka из {@link AbstractIntegrationTest}. Токены выпускает только
 * {@link TestTokens} (SPEC §0, п. 7): контракт claim'ов (authorities, profileId, typ, iss, aud) тот же, что в проде.
 * Токена «без ролей» больше нет: JwtVerifier отвергает пустые authorities (401) на уровне B1.
 */
@DisplayName("GET /api/v1/payments — RBAC Integration Tests")
class PaymentControllerRbacTest extends AbstractIntegrationTest {

    private static final String GET_ALL_PAYMENTS_URL = "/api/v1/payments";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentRepository paymentRepository;

    // ── Подготовка ────────────────────────────────────────────────────────────

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
    }

    // ── Тест 1: ADMIN ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("ADMIN → 200 OK")
    void getAllPayments_withAdminRole_returns200() {
        ResponseEntity<String> response = getPayments(TestTokens.admin());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ── Тест 2: OPERATOR ──────────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR → 200 OK")
    void getAllPayments_withOperatorRole_returns200() {
        ResponseEntity<String> response = getPayments(TestTokens.operator());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    // ── Тест 3: клиент → 403 ──────────────────────────────────────────────────

    @Test
    @DisplayName("Токен клиента (USER) → 403 Forbidden")
    void getAllPayments_withUserRole_returns403() {
        ResponseEntity<String> response = getPayments(TestTokens.user(1001L));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ── Тест 4: нет заголовка → 401 ──────────────────────────────────────────

    @Test
    @DisplayName("Запрос без Authorization header → 401 Unauthorized")
    void getAllPayments_withNoAuthHeader_returns401() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> response = restTemplate.exchange(
                GET_ALL_PAYMENTS_URL,
                HttpMethod.GET,
                new HttpEntity<>(headers),
                String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ── Тест 5: просроченный токен → 401 ─────────────────────────────────────

    @Test
    @DisplayName("Просроченный токен ADMIN → 401 Unauthorized")
    void getAllPayments_withExpiredToken_returns401() {
        ResponseEntity<String> response = getPayments(TestTokens.expired(Role.ADMIN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ── Тест 6: ADMIN видит данные + пагинация ────────────────────────────────

    @Test
    @DisplayName("ADMIN видит платежи; page=0&size=1 возвращает ровно 1 элемент из 2")
    void getAllPayments_adminSeesTwoPayments_paginationWorks() {
        // Given — два платежа от разных клиентов
        createPaymentAsClient(2001L, "40817810099910004312",
                new BigDecimal("100.00"), "RUB");
        createPaymentAsClient(2002L, "40817810099910004313",
                new BigDecimal("200.00"), "RUB");

        // When — admin запрашивает page=0, size=1
        ResponseEntity<String> response = restTemplate.exchange(
                GET_ALL_PAYMENTS_URL + "?page=0&size=1",
                HttpMethod.GET,
                buildGetRequest(TestTokens.admin()),
                String.class
        );

        // Then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"totalElements\":2");
        assertThat(response.getBody()).contains("\"size\":1");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** GET /api/v1/payments с указанным токеном. */
    private ResponseEntity<String> getPayments(String token) {
        return restTemplate.exchange(
                GET_ALL_PAYMENTS_URL,
                HttpMethod.GET,
                buildGetRequest(token),
                String.class
        );
    }

    private HttpEntity<Void> buildGetRequest(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.AUTHORIZATION, TestTokens.bearer(token));
        return new HttpEntity<>(headers);
    }

    /**
     * Создаёт платёж через HTTP POST от имени клиента с указанным profileId.
     * Используется для наполнения БД перед тестом пагинации.
     */
    private void createPaymentAsClient(long profileId, String recipient,
                                       BigDecimal amount, String currency) {
        CreatePaymentRequest request = new CreatePaymentRequest(
                recipient, amount, currency, "test payment"
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, TestTokens.bearer(TestTokens.user(profileId)));

        ResponseEntity<PaymentResponse> response = restTemplate.exchange(
                "/api/v1/payments",
                HttpMethod.POST,
                new HttpEntity<>(request, headers),
                PaymentResponse.class
        );
        assertThat(response.getStatusCode().is2xxSuccessful())
                .as("Не удалось создать платёж для клиента %s", profileId)
                .isTrue();
    }
}

