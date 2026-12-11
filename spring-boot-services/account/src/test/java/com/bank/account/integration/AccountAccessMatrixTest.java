package com.bank.account.integration;

import com.bank.account.dto.AccountDto;
import com.bank.account.entity.Account;
import com.bank.account.outbox.OutboxRepository;
import com.bank.account.repository.AccountRepository;
import com.bank.account.service.AccountService;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Матрица доступа account (SPEC §2, приёмка B7): роль × ресурс. Запросы идут через MockMvc сквозь всю цепочку
 * фильтров Spring Security с настоящими токенами {@link TestTokens} — ни {@code @WithMockUser}, ни самодельных
 * токенов. Пути без {@code context-path} ({@code /api/account} в MockMvc не применяется).
 *
 * <p>У каждого теста свои profileId клиентов и свои accountNumber/bankDetailsId (счётчики ниже): тесты не чистят
 * БД и outbox ({@code deleteAll()} запрещён — работает OutboxRelayScheduler), поэтому не мешают друг другу.
 */
@DisplayName("Account — матрица доступа (роль × ресурс)")
class AccountAccessMatrixTest extends AbstractIntegrationTest {

    private static final AtomicLong CLIENT_IDS  = new AtomicLong(20_000);
    private static final AtomicLong ACCOUNT_SEQ = new AtomicLong(700_000);

    private static final String CLIENT_ACCOUNTS_ACTION = "GET /api/v1/clients/{profileId}/accounts";
    private static final String ACCOUNT_BY_ID_ACTION   = "GET /api/v1/accounts/{id}";
    private static final String ALL_ACCOUNTS_RESOURCE  = "/api/v1/accounts";

    @Autowired private MockMvc           mvc;
    @Autowired private ObjectMapper      objectMapper;
    @Autowired private AccountService    accountService;
    @Autowired private AccountRepository accountRepository;
    @Autowired private OutboxRepository  outboxRepository;

    /** JUnit создаёт новый экземпляр на каждый тест → у каждого теста свои клиенты. */
    private final long clientA = CLIENT_IDS.incrementAndGet();
    private final long clientB = CLIENT_IDS.incrementAndGet();

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 (JSON §4.2) и на чтение, и на запись")
    void noToken_401() throws Exception {
        get("/api/v1/accounts", null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        get("/api/v1/clients/" + clientA + "/accounts", null)
                .andExpect(status().isUnauthorized());
        post("/api/v1/clients/" + clientA + "/accounts", validBody(), null)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("Просроченный токен → 401")
    void expiredToken_401() throws Exception {
        get("/api/v1/clients/" + clientA + "/accounts", TestTokens.expired(Role.USER))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        get("/api/v1/accounts", TestTokens.expired(Role.ADMIN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Токен с чужой подписью → 401")
    void foreignSignature_401() throws Exception {
        get("/api/v1/accounts", TestTokens.signedWithOtherSecret(Role.ADMIN))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        post("/api/v1/clients/" + clientA + "/accounts", validBody(),
                TestTokens.signedWithOtherSecret(Role.ADMIN))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Мусор вместо токена → 401")
    void garbageToken_401() throws Exception {
        get("/api/v1/accounts", "not-a-jwt")
                .andExpect(status().isUnauthorized());
    }

    // ── USER A ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("USER A: GET /clients/A/accounts → 200 и видит свой счёт")
    void user_readsOwnAccounts_200() throws Exception {
        AccountDto own = createAccountFor(clientA);

        get("/api/v1/clients/" + clientA + "/accounts", TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(own.getId()))
                .andExpect(jsonPath("$[0].profileId").value(clientA));
    }

    @Test
    @DisplayName("USER A: GET /clients/B/accounts → 403 (ACCESS_DENIED)")
    void user_readsOtherClientAccounts_403() throws Exception {
        createAccountFor(clientB);

        get("/api/v1/clients/" + clientB + "/accounts", TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("USER A: GET /accounts (все клиенты) → 403")
    void user_readsAllAccounts_403() throws Exception {
        get("/api/v1/accounts", TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    @DisplayName("USER A: GET /accounts/{id своего счёта} → 200")
    void user_readsOwnAccountById_200() throws Exception {
        AccountDto own = createAccountFor(clientA);

        get("/api/v1/accounts/" + own.getId(), TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(own.getId()))
                .andExpect(jsonPath("$.profileId").value(clientA));
    }

    @Test
    @DisplayName("USER A: GET /accounts/{id счёта B} → 404, неотличимо от несуществующего")
    void user_readsOtherClientAccountById_404() throws Exception {
        AccountDto ofB = createAccountFor(clientB);
        long missingId = ofB.getId() + 1_000_000;

        String foreign = get("/api/v1/accounts/" + ofB.getId(), TestTokens.user(clientA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String missing = get("/api/v1/accounts/" + missingId, TestTokens.user(clientA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();

        // одинаковый формат сообщения: различается только запрошенный id
        assertThat(readTree(foreign).path("message").asText())
                .isEqualTo("Account not found with id: " + ofB.getId());
        assertThat(readTree(missing).path("message").asText())
                .isEqualTo("Account not found with id: " + missingId);
    }

    @Test
    @DisplayName("USER A: POST /clients/A/accounts → 403 (открывает счёт только ADMIN)")
    void user_createsAccount_403() throws Exception {
        post("/api/v1/clients/" + clientA + "/accounts", validBody(), TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(accountRepository.findAllByProfileId(clientA)).isEmpty();
    }

    // ── OPERATOR ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR: GET /clients/B/accounts → 200 и staff.access в outbox с targetProfileId=B")
    void operator_readsClientAccounts_200_andAudited() throws Exception {
        staffReadsClientAccounts(TestTokens.operator(), "OPERATOR");
    }

    @Test
    @DisplayName("OPERATOR: GET /accounts/{id счёта B} → 200, чтение чужих данных аудируется")
    void operator_readsAccountById_200_andAudited() throws Exception {
        staffReadsAccountById(TestTokens.operator(), "OPERATOR");
    }

    @Test
    @DisplayName("OPERATOR: GET /accounts → 200, аудита нет (у списка нет targetProfileId)")
    void operator_readsAllAccounts_200_notAudited() throws Exception {
        createAccountFor(clientA);
        long before = allAccountsAuditEvents();

        get("/api/v1/accounts", TestTokens.operator()).andExpect(status().isOk());

        assertThat(allAccountsAuditEvents()).isEqualTo(before);
    }

    @Test
    @DisplayName("OPERATOR: POST /clients/A/accounts → 403")
    void operator_createsAccount_403() throws Exception {
        post("/api/v1/clients/" + clientA + "/accounts", validBody(), TestTokens.operator())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(accountRepository.findAllByProfileId(clientA)).isEmpty();
    }

    // ── ADMIN ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ADMIN: GET /clients/B/accounts → 200 и staff.access в outbox с targetProfileId=B")
    void admin_readsClientAccounts_200_andAudited() throws Exception {
        staffReadsClientAccounts(TestTokens.admin(), "ADMIN");
    }

    @Test
    @DisplayName("ADMIN: GET /accounts/{id счёта B} → 200, чтение чужих данных аудируется")
    void admin_readsAccountById_200_andAudited() throws Exception {
        staffReadsAccountById(TestTokens.admin(), "ADMIN");
    }

    @Test
    @DisplayName("ADMIN: GET /accounts → 200")
    void admin_readsAllAccounts_200() throws Exception {
        get("/api/v1/accounts", TestTokens.admin()).andExpect(status().isOk());
    }

    @Test
    @DisplayName("ADMIN: POST /clients/A/accounts → 200, счёт создан с profileId из пути (из тела игнорируется)")
    void admin_createsAccount_200_profileIdFromPath() throws Exception {
        Map<String, Object> body = validBody();
        body.put("profileId", clientB); // подмена владельца в теле не должна сработать

        String response = post("/api/v1/clients/" + clientA + "/accounts", body, TestTokens.admin())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileId").value(clientA))
                .andReturn().getResponse().getContentAsString();

        long id = readTree(response).path("id").asLong();
        Account saved = accountRepository.findById(id).orElseThrow();
        assertThat(saved.getProfileId()).isEqualTo(clientA);
        assertThat(saved.getAccountNumber()).isEqualTo(body.get("accountNumber"));
        assertThat(accountRepository.findAllByProfileId(clientB)).isEmpty();
    }

    @Test
    @DisplayName("ADMIN: POST с id существующего счёта в теле → создаётся НОВАЯ запись, старая не изменена (D6)")
    void admin_createsAccount_bodyIdIgnored_existingUntouched() throws Exception {
        AccountDto existing = createAccountFor(clientB);

        Map<String, Object> body = validBody();
        body.put("id", existing.getId());
        body.put("profileId", clientB);

        String response = post("/api/v1/clients/" + clientA + "/accounts", body, TestTokens.admin())
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        long newId = readTree(response).path("id").asLong();
        assertThat(newId).isNotEqualTo(existing.getId());

        Account untouched = accountRepository.findById(existing.getId()).orElseThrow();
        assertThat(untouched.getProfileId()).isEqualTo(clientB);
        assertThat(untouched.getAccountNumber()).isEqualTo(existing.getAccountNumber());
        assertThat(untouched.getBankDetailsId()).isEqualTo(existing.getBankDetailsId());
        assertThat(untouched.getMoney()).isEqualByComparingTo(existing.getMoney());
    }

    @Test
    @DisplayName("ADMIN: POST с некорректным телом → 400 BAD_REQUEST (тело §4.2)")
    void admin_createsAccount_invalidBody_400() throws Exception {
        Map<String, Object> badNumber = validBody();
        badNumber.put("accountNumber", "123");
        post("/api/v1/clients/" + clientA + "/accounts", badNumber, TestTokens.admin())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        Map<String, Object> noMoney = validBody();
        noMoney.remove("money");
        post("/api/v1/clients/" + clientA + "/accounts", noMoney, TestTokens.admin())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));

        assertThat(accountRepository.findAllByProfileId(clientA)).isEmpty();
    }

    @Test
    @DisplayName("ADMIN: POST с занятым accountNumber → 400 BAD_REQUEST (дубликат из валидатора)")
    void admin_createsAccount_duplicateNumber_400() throws Exception {
        AccountDto existing = createAccountFor(clientB);

        Map<String, Object> body = validBody();
        body.put("accountNumber", existing.getAccountNumber());
        post("/api/v1/clients/" + clientA + "/accounts", body, TestTokens.admin())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    // ── 403, а не 500 (D8): нет catch-all ─────────────────────────────────────

    @Test
    @DisplayName("Запрет доступа отвечает 403 с телом §4.2, а не 500")
    void forbidden_isNot500_bodyFollowsContract() throws Exception {
        String body = post("/api/v1/clients/" + clientA + "/accounts", validBody(), TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = readTree(body);
        assertThat(json.path("code").asText()).isEqualTo("ACCESS_DENIED");
        assertThat(json.hasNonNull("message")).isTrue();
        assertThat(json.hasNonNull("timestamp")).isTrue();
    }

    // ── Страница: границы и порядок ───────────────────────────────────────────

    @Test
    @DisplayName("GET /accounts: size=0, size=101 и page=-1 → 400 BAD_REQUEST")
    void allAccounts_badPageParams_400() throws Exception {
        for (String query : List.of("size=0", "size=101", "page=-1")) {
            get("/api/v1/accounts?" + query, TestTokens.admin())
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        }
    }

    @Test
    @DisplayName("GET /accounts: size=100 допустим; формат content/total/page/size; порядок по id стабилен")
    void allAccounts_pageFormat_andStableOrder() throws Exception {
        createAccountFor(clientA);
        createAccountFor(clientA);
        createAccountFor(clientB);

        String response = get("/api/v1/accounts?page=0&size=100", TestTokens.operator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.total").isNumber())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = readTree(response);
        JsonNode content = json.path("content");
        assertThat(content.size()).isGreaterThanOrEqualTo(3);
        assertThat(json.path("total").asLong()).isGreaterThanOrEqualTo(3);

        List<Long> ids = new ArrayList<>();
        content.forEach(node -> ids.add(node.path("id").asLong()));
        assertThat(ids).isSorted();
    }

    // ── Аудит: клиент, читающий свои данные, не аудируется ────────────────────

    @Test
    @DisplayName("Клиент читает свои данные — аудита нет")
    void user_ownRead_isNotAudited() throws Exception {
        AccountDto own = createAccountFor(clientA);

        get("/api/v1/clients/" + clientA + "/accounts", TestTokens.user(clientA)).andExpect(status().isOk());
        get("/api/v1/accounts/" + own.getId(), TestTokens.user(clientA)).andExpect(status().isOk());

        assertThat(staffAccessEventsFor(clientA)).isEmpty();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private void staffReadsClientAccounts(String staffToken, String expectedRole) throws Exception {
        createAccountFor(clientB);

        get("/api/v1/clients/" + clientB + "/accounts", staffToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // аудит пишется до ответа (fail-closed), ждать relay не нужно — проверяем строку outbox
        List<JsonNode> events = staffAccessEventsFor(clientB);
        assertThat(events).hasSize(1);
        JsonNode event = events.get(0);
        assertThat(event.path("targetProfileId").asLong()).isEqualTo(clientB);
        assertThat(event.path("actorRole").asText()).isEqualTo(expectedRole);
        assertThat(event.path("actorUserId").asText()).isNotBlank();
        assertThat(event.path("action").asText()).isEqualTo(CLIENT_ACCOUNTS_ACTION);
        assertThat(event.path("resource").asText()).isEqualTo("/api/v1/clients/" + clientB + "/accounts");
    }

    private void staffReadsAccountById(String staffToken, String expectedRole) throws Exception {
        AccountDto ofB = createAccountFor(clientB);

        get("/api/v1/accounts/" + ofB.getId(), staffToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileId").value(clientB));

        List<JsonNode> events = staffAccessEventsFor(clientB);
        assertThat(events).hasSize(1);
        assertThat(events.get(0).path("action").asText()).isEqualTo(ACCOUNT_BY_ID_ACTION);
        assertThat(events.get(0).path("resource").asText()).isEqualTo("/api/v1/accounts/" + ofB.getId());
        assertThat(events.get(0).path("actorRole").asText()).isEqualTo(expectedRole);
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

    /** Число событий staff.access от общего списка ({@code resource} = /api/v1/accounts). */
    private long allAccountsAuditEvents() {
        return outboxRepository.findAll().stream()
                .filter(e -> "staff.access".equals(e.getTopic()))
                .map(e -> readTree(e.getPayload()))
                .filter(node -> ALL_ACCOUNTS_RESOURCE.equals(node.path("resource").asText()))
                .count();
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Not a JSON: " + json, e);
        }
    }

    /** Счёт клиента, созданный напрямую через сервис (уникальные номера на каждый вызов). */
    private AccountDto createAccountFor(long profileId) {
        long n = ACCOUNT_SEQ.incrementAndGet();
        AccountDto dto = AccountDto.builder()
                .profileId(profileId)
                .accountNumber(uniqueAccountNumber(n))
                .passportId(n)
                .bankDetailsId(n)
                .money(new BigDecimal("1000.00"))
                .build();
        return accountService.createNewAccount(dto);
    }

    private static String uniqueAccountNumber(long n) {
        return String.format("%020d", 70_000_000_000_000_000L + n);
    }

    /** Корректное тело POST с уникальными accountNumber/bankDetailsId. */
    private Map<String, Object> validBody() {
        long n = ACCOUNT_SEQ.incrementAndGet();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountNumber", uniqueAccountNumber(n));
        body.put("passportId", n);
        body.put("bankDetailsId", n);
        body.put("money", new BigDecimal("2500.00"));
        return body;
    }

    private ResultActions post(String url, Map<String, Object> body, String token) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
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

