package com.bank.payment.integration;

import com.bank.payment.dto.CreatePaymentRequest;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.outbox.OutboxRepository;
import com.bank.security.JwtIssuer;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Матрица доступа payment-api (SPEC §2, приёмка B6): роль × ресурс. Запросы идут через MockMvc сквозь всю цепочку
 * фильтров Spring Security с настоящими токенами {@link TestTokens} — ни {@code @WithMockUser}, ни самодельных токенов.
 *
 * <p>У каждого теста свои profileId клиентов (счётчик ниже): тесты не чистят БД и outbox, поэтому не мешают друг
 * другу и не гоняются с OutboxRelayScheduler.
 *
 * <p>Не продублировано: {@code typ ≠ access → 401}. {@code TestTokens} такой токен не выпускает (по замыслу B1:
 * битые токены строит только тестовый {@code RawTokens} ядра), а самодельный токен запрещён SPEC §0, п. 7.
 * Правило проверено в {@code JwtVerifierTest} модуля bank-security-core.
 */
@DisplayName("Payment API — матрица доступа (роль × ресурс)")
class PaymentAccessMatrixTest extends AbstractIntegrationTest {

    private static final AtomicLong IDS = new AtomicLong(10_000);
    private static final String RECIPIENT = "40817810099910004312";
    private static final String CLIENT_PAYMENTS_ACTION = "GET /api/v1/clients/{profileId}/payments";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OutboxRepository outboxRepository;

    /** JUnit создаёт новый экземпляр на каждый тест → у каждого теста свои клиенты. */
    private final long clientA = IDS.incrementAndGet();
    private final long clientB = IDS.incrementAndGet();

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 (JSON §4.2) и на чтение, и на запись")
    void noToken_401() throws Exception {
        get("/api/v1/payments", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        postPayment(null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        get("/api/v1/clients/" + clientA + "/payments", null)
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Просроченный токен → 401")
    void expiredToken_401() throws Exception {
        get("/api/v1/clients/" + clientA + "/payments", TestTokens.expired(Role.USER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        get("/api/v1/payments", TestTokens.expired(Role.ADMIN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Токен с чужой подписью → 401")
    void foreignSignature_401() throws Exception {
        get("/api/v1/payments", TestTokens.signedWithOtherSecret(Role.ADMIN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        postPayment(TestTokens.signedWithOtherSecret(Role.USER))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Мусор вместо токена → 401")
    void garbageToken_401() throws Exception {
        get("/api/v1/payments", "not-a-jwt")
                .andExpect(status().isUnauthorized());
    }

    // ── USER A ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("USER A: POST /payments → 200, clientId платежа = его profileId")
    void user_createsOwnPayment_200() throws Exception {
        postPayment(TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value(String.valueOf(clientA)))
                .andExpect(jsonPath("$.status").value("CREATED"));
    }

    @Test
    @DisplayName("USER A: GET /clients/A/payments → 200 и видит свой платёж")
    void user_readsOwnPayments_200() throws Exception {
        createPaymentAs(clientA);

        get("/api/v1/clients/" + clientA + "/payments", TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].clientId").value(String.valueOf(clientA)));
    }

    @Test
    @DisplayName("USER A: GET /clients/B/payments → 403 (ACCESS_DENIED)")
    void user_readsOtherClientPayments_403() throws Exception {
        get("/api/v1/clients/" + clientB + "/payments", TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("USER A: GET /payments (все клиенты) → 403")
    void user_readsAllPayments_403() throws Exception {
        get("/api/v1/payments", TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("USER A: GET /payments/{id своего платежа} → 200")
    void user_readsOwnPaymentById_200() throws Exception {
        long paymentId = createPaymentAs(clientA);

        get("/api/v1/payments/" + paymentId, TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(paymentId));
    }

    @Test
    @DisplayName("USER A: GET /payments/{id платежа B} → 404 (существование не раскрываем)")
    void user_readsOtherClientPaymentById_404() throws Exception {
        long paymentOfB = createPaymentAs(clientB);

        get("/api/v1/payments/" + paymentOfB, TestTokens.user(clientA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        // чужой и несуществующий неразличимы
        get("/api/v1/payments/" + (paymentOfB + 1_000_000), TestTokens.user(clientA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("USER A: GET /payments/by-key/{чужой или неизвестный ключ} → 404")
    void user_readsUnknownKey_404() throws Exception {
        get("/api/v1/payments/by-key/no-such-key", TestTokens.user(clientA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // ── OPERATOR / ADMIN ──────────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR: GET /clients/B/payments → 200 и staff.access в outbox с targetProfileId=B")
    void operator_readsClientPayments_200_andAudited() throws Exception {
        staffReadsClientPayments(TestTokens.operator(), "OPERATOR");
    }

    @Test
    @DisplayName("ADMIN: GET /clients/B/payments → 200 и staff.access в outbox с targetProfileId=B")
    void admin_readsClientPayments_200_andAudited() throws Exception {
        staffReadsClientPayments(TestTokens.admin(), "ADMIN");
    }

    @Test
    @DisplayName("OPERATOR и ADMIN: GET /payments → 200")
    void staff_readsAllPayments_200() throws Exception {
        get("/api/v1/payments", TestTokens.operator()).andExpect(status().isOk());
        get("/api/v1/payments", TestTokens.admin()).andExpect(status().isOk());
    }

    @Test
    @DisplayName("OPERATOR и ADMIN: POST /payments → 403 (платёж создаёт только клиент)")
    void staff_createsPayment_403() throws Exception {
        postPayment(TestTokens.operator())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        postPayment(TestTokens.admin())
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("OPERATOR: GET /payments/{id платежа B} → 200, чтение чужих данных аудируется")
    void staff_readsPaymentById_200_andAudited() throws Exception {
        long paymentOfB = createPaymentAs(clientB);

        get("/api/v1/payments/" + paymentOfB, TestTokens.operator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value(String.valueOf(clientB)));

        List<JsonNode> events = staffAccessEventsFor(clientB);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).path("action").asText()).isEqualTo("GET /api/v1/payments/{paymentId}");
        assertThat(events.get(0).path("resource").asText()).isEqualTo("/api/v1/payments/" + paymentOfB);
        assertThat(events.get(0).path("actorRole").asText()).isEqualTo("OPERATOR");
    }

    @Test
    @DisplayName("OPERATOR: GET /payments/by-key/{key} → 403 (только клиент, свой платёж)")
    void staff_readsByKey_403() throws Exception {
        get("/api/v1/payments/by-key/any-key", TestTokens.operator())
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Клиент читает свои данные — аудита нет")
    void user_ownRead_isNotAudited() throws Exception {
        createPaymentAs(clientA);

        get("/api/v1/clients/" + clientA + "/payments", TestTokens.user(clientA)).andExpect(status().isOk());

        assertThat(staffAccessEventsFor(clientA)).isEmpty();
    }

    // ── Контракт токена (регрессия «roles / authorities») ─────────────────────

    @Test
    @DisplayName("Токен ADMIN от JwtIssuer открывает GET /payments (контракт authorities)")
    void tokenFromIssuerWithAdminRole_opensGetAllPayments() throws Exception {
        String token = new JwtIssuer(TestTokens.TEST_SETTINGS)
                .issue("admin-1", null, List.of(Role.ADMIN), Duration.ofMinutes(5));

        get("/api/v1/payments", token).andExpect(status().isOk());
    }

    // ── Список клиента: фильтр и пагинация ────────────────────────────────────

    @Test
    @DisplayName("GET /clients/A/payments?status= фильтрует по статусу; неизвестный статус → 400")
    void clientPayments_statusFilter() throws Exception {
        createPaymentAs(clientA);
        String token = TestTokens.user(clientA);

        get("/api/v1/clients/" + clientA + "/payments?status=CREATED", token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        get("/api/v1/clients/" + clientA + "/payments?status=FAILED", token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));
        get("/api/v1/clients/" + clientA + "/payments?status=NOT_A_STATUS", token)
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Размер страницы вне 1..200 → 400 BAD_REQUEST (тело §4.2)")
    void clientPayments_badPageSize_400() throws Exception {
        get("/api/v1/clients/" + clientA + "/payments?size=0", TestTokens.user(clientA))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private void staffReadsClientPayments(String staffToken, String expectedRole) throws Exception {
        createPaymentAs(clientB);

        get("/api/v1/clients/" + clientB + "/payments", staffToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        // аудит пишется до ответа (fail-closed), ждать relay не нужно — проверяем строку outbox
        List<JsonNode> events = staffAccessEventsFor(clientB);
        assertThat(events).hasSize(1);
        JsonNode event = events.get(0);
        assertThat(event.path("targetProfileId").asLong()).isEqualTo(clientB);
        assertThat(event.path("actorRole").asText()).isEqualTo(expectedRole);
        assertThat(event.path("actorUserId").asText()).isNotBlank();
        assertThat(event.path("action").asText()).isEqualTo(CLIENT_PAYMENTS_ACTION);
        assertThat(event.path("resource").asText()).isEqualTo("/api/v1/clients/" + clientB + "/payments");
    }

    /** Записи outbox топика staff.access, у которых targetProfileId = указанному клиенту. */
    private List<JsonNode> staffAccessEventsFor(long targetProfileId) {
        return outboxRepository.findAll().stream()
                .filter(e -> "staff.access".equals(e.getTopic()))
                .filter(e -> String.valueOf(targetProfileId).equals(e.getPartitionKey()))
                .map(e -> readTree(e.getPayload()))
                .filter(node -> node.path("targetProfileId").asLong(-1) == targetProfileId)
                .toList();
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Outbox payload is not JSON", e);
        }
    }

    /** POST /payments от имени клиента; возвращает id созданного платежа. */
    private long createPaymentAs(long profileId) throws Exception {
        String body = postPayment(TestTokens.user(profileId))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        PaymentResponse response = objectMapper.readValue(body, PaymentResponse.class);
        return response.getId();
    }

    private ResultActions postPayment(String token) throws Exception {
        String json = objectMapper.writeValueAsString(
                new CreatePaymentRequest(RECIPIENT, new BigDecimal("100.00"), "RUB", "matrix"));
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post("/api/v1/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json);
        return send(request, token);
    }

    private ResultActions get(String url, String token) throws Exception {
        return send(MockMvcRequestBuilders.get(url), token);
    }

    /** token == null — запрос без заголовка Authorization. */
    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(token));
        }
        return mvc.perform(request);
    }
}

