package com.bank.account.integration;

import com.bank.account.dto.AccountDto;
import com.bank.account.entity.CreditCard;
import com.bank.account.enums.CardStatus;
import com.bank.account.enums.CardType;
import com.bank.account.outbox.OutboxRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.service.AccountService;
import com.bank.security.Role;
import com.bank.security.testing.TestTokens;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Матрица доступа к картам (SPEC §2, приёмка B8): 8 действий × {USER-владелец, USER-чужой клиент, OPERATOR, ADMIN}.
 * Запросы идут через MockMvc сквозь всю цепочку фильтров безопасности с настоящими токенами {@link TestTokens}
 * (ни {@code @WithMockUser}, ни самодельных токенов); пути без {@code context-path}.
 *
 * <p>Ожидаемые коды (карта своя / чужая — относительно клиента из токена):
 * <pre>
 *                   USER своя  USER чужая  OPERATOR  ADMIN
 * create             201        403         403       201
 * get by id          200        404         200       200
 * get by account     200        403         200       200
 * client cards       200        403         200       200
 * block              200        404         200       200
 * unblock            403        403         200       200
 * limit              200        404         403       200
 * delete             403        403         403       204
 * </pre>
 * Чужая карта по id и несуществующая неотличимы (404), чужой счёт по id — 403 (см. {@code CardAccessGuard}).
 *
 * <p>БД и outbox не чистим ({@code deleteAll()} запрещён — работает OutboxRelayScheduler): у каждого теста свои
 * клиенты, счета и номера карт (счётчики ниже), на каждое действие заводится новая карта.
 */
@DisplayName("Карты — матрица доступа (действие × роль, чужой клиент)")
class CardAccessMatrixTest extends AbstractIntegrationTest {

    private static final AtomicLong CLIENT_IDS  = new AtomicLong(30_000);
    private static final AtomicLong ACCOUNT_SEQ = new AtomicLong(900_000);
    private static final AtomicLong CARD_SEQ    = new AtomicLong(6_000_000_000L);

    private static final String CARD_BY_ID_ACTION   = "GET /api/cards/{id}";
    private static final String CARDS_BY_ACC_ACTION = "GET /api/cards/account/{accountId}";
    private static final String CLIENT_CARDS_ACTION = "GET /api/v1/clients/{profileId}/cards";

    /** Действия матрицы. */
    private enum Act { CREATE, GET_BY_ID, GET_BY_ACCOUNT, CLIENT_CARDS, BLOCK, UNBLOCK, LIMIT, DELETE }

    @Autowired private MockMvc              mvc;
    @Autowired private ObjectMapper         objectMapper;
    @Autowired private AccountService       accountService;
    @Autowired private CreditCardRepository creditCardRepository;
    @Autowired private OutboxRepository     outboxRepository;

    /** JUnit создаёт новый экземпляр на каждый тест → у каждого теста свои клиенты и счета. */
    private final long clientA = CLIENT_IDS.incrementAndGet();
    private final long clientB = CLIENT_IDS.incrementAndGet();
    private long accountA;
    private long accountB;

    @BeforeEach
    void setUp() {
        accountA = createAccountFor(clientA).getId();
        accountB = createAccountFor(clientB).getId();
    }

    // ── Без токена / невалидный токен → 401 ──────────────────────────────────

    @Test
    @DisplayName("Без токена → 401 (JSON §4.2) на все 8 действий")
    void noToken_401() throws Exception {
        for (Act act : Act.values()) {
            run(act, clientB, accountB, null)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
    }

    @Test
    @DisplayName("Просроченный токен, чужая подпись, мусор → 401")
    void badTokens_401() throws Exception {
        run(Act.GET_BY_ID, clientA, accountA, TestTokens.expired(Role.ADMIN))
                .andExpect(status().isUnauthorized());
        run(Act.DELETE, clientA, accountA, TestTokens.signedWithOtherSecret(Role.ADMIN))
                .andExpect(status().isUnauthorized());
        run(Act.CLIENT_CARDS, clientA, accountA, "not-a-jwt")
                .andExpect(status().isUnauthorized());
    }

    // ── USER-владелец: свои карты ─────────────────────────────────────────────

    @Test
    @DisplayName("USER-владелец: своё — create 201, чтение 200, block 200, limit 200; unblock и delete — 403")
    void user_ownCards() throws Exception {
        String token = TestTokens.user(clientA);

        expect(201, Act.CREATE, clientA, accountA, token);
        expect(200, Act.GET_BY_ID, clientA, accountA, token);
        expect(200, Act.GET_BY_ACCOUNT, clientA, accountA, token);
        expect(200, Act.CLIENT_CARDS, clientA, accountA, token);
        expect(200, Act.BLOCK, clientA, accountA, token);
        expect(403, Act.UNBLOCK, clientA, accountA, token);
        expect(200, Act.LIMIT, clientA, accountA, token);
        expect(403, Act.DELETE, clientA, accountA, token);
    }

    @Test
    @DisplayName("USER-владелец: выданная карта принадлежит счёту клиента, ответ без PAN и CVV")
    void user_createdCardBelongsToOwnAccount_noSecretsInResponse() throws Exception {
        String body = run(Act.CREATE, clientA, accountA, TestTokens.user(clientA))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(accountA))
                .andExpect(jsonPath("$.cardNumber").doesNotExist())
                .andExpect(jsonPath("$.cvv").doesNotExist())
                .andExpect(jsonPath("$.cvvHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();

        assertThat(readTree(body).path("maskedCardNumber").asText()).matches("\\d{4} \\*{4} \\*{4} \\d{4}");
    }

    @Test
    @DisplayName("USER-владелец: GET /clients/A/cards возвращает карту клиента, GET /{id} — без staff-аудита")
    void user_readsOwnCards_noAudit() throws Exception {
        CreditCard own = newCard(accountA);

        run(Act.CLIENT_CARDS, clientA, accountA, TestTokens.user(clientA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(own.getId()));
        mvc.perform(withToken(MockMvcRequestBuilders.get("/api/cards/" + own.getId()), TestTokens.user(clientA)))
                .andExpect(status().isOk());

        assertThat(staffAccessEventsFor(clientA)).isEmpty();
    }

    // ── USER A против клиента B ───────────────────────────────────────────────

    @Test
    @DisplayName("USER A → объекты клиента B: карта по id — 404, счёт и список клиента — 403, block/limit — 404")
    void user_foreignClient_denied() throws Exception {
        String token = TestTokens.user(clientA);

        expect(403, Act.CREATE, clientB, accountB, token);
        expect(404, Act.GET_BY_ID, clientB, accountB, token);
        expect(403, Act.GET_BY_ACCOUNT, clientB, accountB, token);
        expect(403, Act.CLIENT_CARDS, clientB, accountB, token);
        expect(404, Act.BLOCK, clientB, accountB, token);
        expect(403, Act.UNBLOCK, clientB, accountB, token);
        expect(404, Act.LIMIT, clientB, accountB, token);
        expect(403, Act.DELETE, clientB, accountB, token);
    }

    @Test
    @DisplayName("USER A → чужая карта: тело 404 совпадает с несуществующей картой, чужая карта не изменена, аудита нет")
    void user_foreignCard_indistinguishableFromMissing_andUntouched() throws Exception {
        CreditCard ofB = newCard(accountB);

        String foreign = mvc.perform(withToken(MockMvcRequestBuilders.patch("/api/cards/" + ofB.getId() + "/block"),
                        TestTokens.user(clientA)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        String missing = mvc.perform(withToken(MockMvcRequestBuilders.patch("/api/cards/999999999/block"),
                        TestTokens.user(clientA)))
                .andExpect(status().isNotFound())
                .andReturn().getResponse().getContentAsString();

        assertThat(readTree(foreign).path("code").asText()).isEqualTo(readTree(missing).path("code").asText());
        assertThat(creditCardRepository.findById(ofB.getId()).orElseThrow().getStatus())
                .isEqualTo(CardStatus.ACTIVE);
        assertThat(staffAccessEventsFor(clientB)).isEmpty();
    }

    @Test
    @DisplayName("USER A → несуществующий счёт при выпуске карты — тот же 403, что и для чужого")
    void user_createOnMissingAccount_403() throws Exception {
        run(Act.CREATE, clientA, 999_999_999L, TestTokens.user(clientA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    // ── OPERATOR ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR: читает любые карты, блокирует и разблокирует; create, limit и delete — 403")
    void operator_matrix() throws Exception {
        String token = TestTokens.operator();

        expect(403, Act.CREATE, clientB, accountB, token);
        expect(200, Act.GET_BY_ID, clientB, accountB, token);
        expect(200, Act.GET_BY_ACCOUNT, clientB, accountB, token);
        expect(200, Act.CLIENT_CARDS, clientB, accountB, token);
        expect(200, Act.BLOCK, clientB, accountB, token);
        expect(200, Act.UNBLOCK, clientB, accountB, token);
        expect(403, Act.LIMIT, clientB, accountB, token);
        expect(403, Act.DELETE, clientB, accountB, token);
    }

    @Test
    @DisplayName("OPERATOR: чтение чужой карты по id аудируется (action, resource, роль, владелец)")
    void operator_readByIdAudited() throws Exception {
        CreditCard ofB = newCard(accountB);

        mvc.perform(withToken(MockMvcRequestBuilders.get("/api/cards/" + ofB.getId()), TestTokens.operator()))
                .andExpect(status().isOk());

        assertAudited(clientB, CARD_BY_ID_ACTION, "/api/cards/" + ofB.getId(), "OPERATOR");
    }

    @Test
    @DisplayName("OPERATOR: чтение карт счёта и карт клиента аудируется")
    void operator_readByAccountAndByClientAudited() throws Exception {
        newCard(accountB);

        run(Act.GET_BY_ACCOUNT, clientB, accountB, TestTokens.operator()).andExpect(status().isOk());
        run(Act.CLIENT_CARDS, clientB, accountB, TestTokens.operator()).andExpect(status().isOk());

        assertAudited(clientB, CARDS_BY_ACC_ACTION, "/api/cards/account/" + accountB, "OPERATOR");
        assertAudited(clientB, CLIENT_CARDS_ACTION, "/api/v1/clients/" + clientB + "/cards", "OPERATOR");
    }

    // ── ADMIN ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("ADMIN: все 8 действий над картами клиента B проходят (create 201, delete 204)")
    void admin_matrix() throws Exception {
        String token = TestTokens.admin();

        expect(201, Act.CREATE, clientB, accountB, token);
        expect(200, Act.GET_BY_ID, clientB, accountB, token);
        expect(200, Act.GET_BY_ACCOUNT, clientB, accountB, token);
        expect(200, Act.CLIENT_CARDS, clientB, accountB, token);
        expect(200, Act.BLOCK, clientB, accountB, token);
        expect(200, Act.UNBLOCK, clientB, accountB, token);
        expect(200, Act.LIMIT, clientB, accountB, token);
        expect(204, Act.DELETE, clientB, accountB, token);
    }

    @Test
    @DisplayName("ADMIN: чтение чужой карты по id и карт счёта аудируется с ролью ADMIN")
    void admin_readAudited() throws Exception {
        CreditCard ofB = newCard(accountB);

        mvc.perform(withToken(MockMvcRequestBuilders.get("/api/cards/" + ofB.getId()), TestTokens.admin()))
                .andExpect(status().isOk());
        run(Act.GET_BY_ACCOUNT, clientB, accountB, TestTokens.admin()).andExpect(status().isOk());

        assertAudited(clientB, CARD_BY_ID_ACTION, "/api/cards/" + ofB.getId(), "ADMIN");
        assertAudited(clientB, CARDS_BY_ACC_ACTION, "/api/cards/account/" + accountB, "ADMIN");
    }

    @Test
    @DisplayName("ADMIN: нет счёта → 404 при выпуске карты; нет карты → 404 при удалении")
    void admin_missingObjects_404() throws Exception {
        run(Act.CREATE, clientB, 999_999_999L, TestTokens.admin())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(withToken(MockMvcRequestBuilders.delete("/api/cards/999999999"), TestTokens.admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("ADMIN: удалённая карта действительно удалена из БД")
    void admin_deleteRemovesCard() throws Exception {
        CreditCard ofB = newCard(accountB);

        mvc.perform(withToken(MockMvcRequestBuilders.delete("/api/cards/" + ofB.getId()), TestTokens.admin()))
                .andExpect(status().isNoContent());

        assertThat(creditCardRepository.findById(ofB.getId())).isEmpty();
    }

    // ── Удалённый эндпоинт ────────────────────────────────────────────────────

    @Test
    @DisplayName("GET /api/cards/number/{cardNumber} удалён: ни USER, ни ADMIN его не находят (404)")
    void getByNumber_removed() throws Exception {
        CreditCard ofA = newCard(accountA);
        String url = "/api/cards/number/" + ofA.getCardNumber();

        mvc.perform(withToken(MockMvcRequestBuilders.get(url), TestTokens.user(clientA)))
                .andExpect(status().isNotFound());
        mvc.perform(withToken(MockMvcRequestBuilders.get(url), TestTokens.admin()))
                .andExpect(status().isNotFound());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Выполняет действие над новой картой владельца и проверяет код ответа. */
    private void expect(int expectedStatus, Act act, long ownerProfile, long ownerAccount, String token)
            throws Exception {
        run(act, ownerProfile, ownerAccount, token)
                .andExpect(status().is(expectedStatus));
    }

    /**
     * Действие над объектами владельца ({@code ownerProfile}, {@code ownerAccount}); токен {@code null} — без
     * заголовка Authorization. Для действий над картой по id заводится новая карта владельца (чтобы delete/block
     * одного шага не влияли на следующий).
     */
    private ResultActions run(Act act, long ownerProfile, long ownerAccount, String token) throws Exception {
        MockHttpServletRequestBuilder request = switch (act) {
            case CREATE -> MockMvcRequestBuilders.post("/api/cards")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(createBody(ownerAccount)));
            case GET_BY_ID -> MockMvcRequestBuilders.get("/api/cards/" + newCard(ownerAccount).getId());
            case GET_BY_ACCOUNT -> MockMvcRequestBuilders.get("/api/cards/account/" + ownerAccount);
            case CLIENT_CARDS -> MockMvcRequestBuilders.get("/api/v1/clients/" + ownerProfile + "/cards");
            case BLOCK -> MockMvcRequestBuilders.patch("/api/cards/" + newCard(ownerAccount).getId() + "/block");
            case UNBLOCK -> MockMvcRequestBuilders.patch("/api/cards/" + newCard(ownerAccount).getId() + "/unblock");
            case LIMIT -> MockMvcRequestBuilders.put("/api/cards/" + newCard(ownerAccount).getId() + "/limit")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(limitBody()));
            case DELETE -> MockMvcRequestBuilders.delete("/api/cards/" + newCard(ownerAccount).getId());
        };
        return mvc.perform(token == null ? request : withToken(request, token));
    }

    private static MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, TestTokens.bearer(token));
    }

    private Map<String, Object> createBody(long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountId", accountId);
        body.put("cardholderName", "John Doe");
        body.put("cardType", "VISA");
        body.put("expiryDate", LocalDate.now().plusYears(3).toString());
        body.put("cvv", "123");
        return body;
    }

    private Map<String, Object> limitBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dailyLimit", new BigDecimal("500.00"));
        body.put("monthlyLimit", new BigDecimal("5000.00"));
        return body;
    }

    /** Карта счёта, сохранённая напрямую (уникальный номер на каждый вызов). */
    private CreditCard newCard(long accountId) {
        CreditCard card = new CreditCard();
        card.setCardNumber(String.format("4%015d", CARD_SEQ.incrementAndGet()));
        card.setAccountId(accountId);
        card.setCardholderName("Test User");
        card.setCardType(CardType.VISA);
        card.setExpiryDate(LocalDate.now().plusYears(3));
        card.setCvvHash("hashed_cvv");
        card.setStatus(CardStatus.ACTIVE);
        return creditCardRepository.save(card);
    }

    /** Счёт клиента, созданный напрямую через сервис (уникальные номера на каждый вызов). */
    private AccountDto createAccountFor(long profileId) {
        long n = ACCOUNT_SEQ.incrementAndGet();
        return accountService.createNewAccount(AccountDto.builder()
                .profileId(profileId)
                .accountNumber(String.format("%020d", 90_000_000_000_000_000L + n))
                .passportId(n)
                .bankDetailsId(n)
                .money(new BigDecimal("1000.00"))
                .build());
    }

    /** Есть ровно одно событие аудита с указанными action/resource/ролью для клиента. */
    private void assertAudited(long targetProfileId, String action, String resource, String actorRole) {
        List<JsonNode> matching = staffAccessEventsFor(targetProfileId).stream()
                .filter(e -> action.equals(e.path("action").asText()))
                .filter(e -> resource.equals(e.path("resource").asText()))
                .toList();
        assertThat(matching).hasSize(1);
        assertThat(matching.get(0).path("actorRole").asText()).isEqualTo(actorRole);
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
            throw new IllegalStateException("Not a JSON: " + json, e);
        }
    }
}
