package com.bank.account.controller;

import com.bank.account.dto.AccountDto;
import com.bank.account.entity.CreditCard;
import com.bank.account.enums.CardStatus;
import com.bank.account.enums.CardType;
import com.bank.account.integration.AbstractIntegrationTest;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.service.AccountService;
import com.bank.security.testing.TestTokens;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Функциональные сценарии карт «по счастливому пути» (B8): настоящие токены {@link TestTokens}, одна цепочка
 * фильтров безопасности, общий синглтон-контейнер из {@link AbstractIntegrationTest}. Профиля {@code test} нет и
 * не нужен. Права по ролям и чужие объекты — в {@code CardAccessMatrixTest}.
 *
 * <p>БД не чистим ({@code deleteAll()} запрещён): у каждого теста свои {@code profileId}, счёт и номера карт.
 */
@DisplayName("Карты — функциональные сценарии")
class CreditCardControllerIntegrationTest extends AbstractIntegrationTest {

    private static final AtomicLong CLIENT_IDS  = new AtomicLong(40_000);
    private static final AtomicLong ACCOUNT_SEQ = new AtomicLong(800_000);
    private static final AtomicLong CARD_SEQ    = new AtomicLong(5_000_000_000L);

    @Autowired private MockMvc               mockMvc;
    @Autowired private ObjectMapper          objectMapper;
    @Autowired private AccountService        accountService;
    @Autowired private CreditCardRepository  creditCardRepository;

    /** Новый экземпляр на каждый тест → у каждого теста свой клиент и свой счёт. */
    private final long profileId = CLIENT_IDS.incrementAndGet();
    private AccountDto account;

    @BeforeEach
    void setUp() {
        long n = ACCOUNT_SEQ.incrementAndGet();
        account = accountService.createNewAccount(AccountDto.builder()
                .profileId(profileId)
                .accountNumber(String.format("%020d", 80_000_000_000_000_000L + n))
                .passportId(n)
                .bankDetailsId(n)
                .money(new BigDecimal("10000.00"))
                .build());
    }

    @Test
    @DisplayName("POST /api/cards (USER, свой счёт) — карта создана, в ответе только маска, без PAN и CVV")
    void shouldCreateCreditCardViaApi() throws Exception {
        mockMvc.perform(withToken(post("/api/cards"), TestTokens.user(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createBody(account.getId()))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.maskedCardNumber").value(matchesPattern(
                        "\\d{4} \\*{4} \\*{4} \\d{4}")))
                .andExpect(jsonPath("$.cardNumber").doesNotExist())
                .andExpect(jsonPath("$.cvv").doesNotExist())
                .andExpect(jsonPath("$.cvvHash").doesNotExist())
                .andExpect(jsonPath("$.accountId").value(account.getId()))
                .andExpect(jsonPath("$.cardholderName").value("John Doe"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    @DisplayName("GET /api/cards/account/{id} (USER, свой счёт) — список карт счёта")
    void shouldGetCardsByAccountId() throws Exception {
        createTestCard();
        createTestCard();

        mockMvc.perform(withToken(get("/api/cards/account/" + account.getId()), TestTokens.user(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));
    }

    @Test
    @DisplayName("GET /api/v1/clients/{profileId}/cards (USER, свой) — карты всех счетов клиента")
    void shouldGetCardsOfClient() throws Exception {
        createTestCard();
        createTestCard();

        mockMvc.perform(withToken(get("/api/v1/clients/" + profileId + "/cards"), TestTokens.user(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].accountId").value(account.getId()));
    }

    @Test
    @DisplayName("GET /api/v1/clients/{profileId}/cards — у клиента нет карт → пустой список")
    void shouldReturnEmptyListWhenNoCards() throws Exception {
        mockMvc.perform(withToken(get("/api/v1/clients/" + profileId + "/cards"), TestTokens.user(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    @DisplayName("PATCH /api/cards/{id}/block (USER, своя карта) — карта заблокирована")
    void shouldBlockCard() throws Exception {
        CreditCard card = createTestCard();

        mockMvc.perform(withToken(patch("/api/cards/" + card.getId() + "/block"), TestTokens.user(profileId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));
    }

    @Test
    @DisplayName("GET /api/cards/{id} — несуществующая карта → 404 (JSON §4.2)")
    void shouldReturn404ForMissingCard() throws Exception {
        mockMvc.perform(withToken(get("/api/cards/999999999"), TestTokens.admin()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    @DisplayName("DELETE /api/cards/{id} (ADMIN) — карта удалена")
    void shouldDeleteCard() throws Exception {
        CreditCard card = createTestCard();

        mockMvc.perform(withToken(delete("/api/cards/" + card.getId()), TestTokens.admin()))
                .andExpect(status().isNoContent());

        assertThat(creditCardRepository.findById(card.getId())).isEmpty();
    }

    @Test
    @DisplayName("GET /api/cards/number/{cardNumber} удалён: поиска карты по номеру больше нет (404)")
    void getByNumberEndpointIsGone() throws Exception {
        CreditCard card = createTestCard();

        mockMvc.perform(withToken(get("/api/cards/number/" + card.getCardNumber()), TestTokens.admin()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Повторная блокировка → 400 (доменная ошибка, а не 500)")
    void blockingTwiceIsBadRequest() throws Exception {
        CreditCard card = createTestCard();
        String token = TestTokens.user(profileId);

        mockMvc.perform(withToken(patch("/api/cards/" + card.getId() + "/block"), token))
                .andExpect(status().isOk());
        mockMvc.perform(withToken(patch("/api/cards/" + card.getId() + "/block"), token))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    @DisplayName("PUT /api/cards/{id}/limit: дневной лимит больше месячного → 400")
    void limitDailyAboveMonthlyIsBadRequest() throws Exception {
        CreditCard card = createTestCard();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dailyLimit", new BigDecimal("900.00"));
        body.put("monthlyLimit", new BigDecimal("100.00"));

        mockMvc.perform(withToken(put("/api/cards/" + card.getId() + "/limit"), TestTokens.user(profileId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    // ── helpers ──────────────────────────────────────────────────────────────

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

    private CreditCard createTestCard() {
        CreditCard card = new CreditCard();
        card.setCardNumber(String.format("4%015d", CARD_SEQ.incrementAndGet()));
        card.setAccountId(account.getId());
        card.setCardholderName("Test User");
        card.setCardType(CardType.VISA);
        card.setExpiryDate(LocalDate.now().plusYears(3));
        card.setCvvHash("hashed_cvv");
        card.setStatus(CardStatus.ACTIVE);
        return creditCardRepository.save(card);
    }
}
