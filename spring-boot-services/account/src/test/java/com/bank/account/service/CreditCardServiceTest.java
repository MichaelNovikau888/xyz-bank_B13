package com.bank.account.service;

import com.bank.account.dto.CreateCreditCardRequest;
import com.bank.account.dto.CreditCardDto;
import com.bank.account.dto.UpdateCardLimitRequest;
import com.bank.account.entity.Account;
import com.bank.account.entity.CreditCard;
import com.bank.account.enums.CardStatus;
import com.bank.account.enums.CardType;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.exception.custom_exceptions.ValidationException;
import com.bank.account.mapper.CreditCardMapper;
import com.bank.account.producers.CardEventProducer;
import com.bank.account.repository.AccountRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.security.CardAccessGuard;
import com.bank.account.security.CardAccessGuard.CardAccess;
import com.bank.account.service.CreditCardService.Owned;
import com.bank.account.utils.CardNumberGenerator;
import com.bank.account.utils.CvvHasher;
import com.bank.security.AccessDeniedException;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Юнит-тест {@link CreditCardServiceImpl} (B8). Проверка владения вынесена в {@link CardAccessGuard} (его
 * правила проверяет {@code CardAccessGuardTest}), здесь guard — мок: проверяем, что каждый метод идёт через
 * него с правильным набором ролей и что {@code profileId} владельца доходит до события карты.
 */
@ExtendWith(MockitoExtension.class)
class CreditCardServiceTest {

    private static final long OWNER_PROFILE = 77L;

    @Mock private CreditCardRepository creditCardRepository;
    @Mock private AccountRepository    accountRepository;
    @Mock private CreditCardMapper     creditCardMapper;
    @Mock private CardNumberGenerator  cardNumberGenerator;
    @Mock private CvvHasher            cvvHasher;
    @Mock private CardEventProducer    cardEventProducer;
    @Mock private CardAccessGuard      cardAccessGuard;

    private CreditCardServiceImpl creditCardService;

    private final BankPrincipal user  = new BankPrincipal("u-77", OWNER_PROFILE, Set.of(Role.USER));
    private final BankPrincipal admin = new BankPrincipal("adm-1", null, Set.of(Role.ADMIN));

    private CreateCreditCardRequest request;
    private Account account;
    private CreditCard creditCard;
    private CreditCardDto creditCardDto;

    @BeforeEach
    void setUp() {
        creditCardService = new CreditCardServiceImpl(creditCardRepository, accountRepository, creditCardMapper,
                cardNumberGenerator, cvvHasher, cardEventProducer, cardAccessGuard);

        request = new CreateCreditCardRequest();
        request.setAccountId(1L);
        request.setCardholderName("John Doe");
        request.setCardType(CardType.VISA);
        request.setExpiryDate(LocalDate.now().plusYears(3));
        request.setCvv("123");

        account = new Account();
        account.setId(1L);
        account.setProfileId(OWNER_PROFILE);
        account.setMoney(BigDecimal.valueOf(10000));

        creditCard = new CreditCard();
        creditCard.setId(1L);
        creditCard.setCardNumber("4111111111111111");
        creditCard.setAccountId(1L);
        creditCard.setCardholderName("John Doe");
        creditCard.setCardType(CardType.VISA);
        creditCard.setStatus(CardStatus.ACTIVE);
        creditCard.setExpiryDate(LocalDate.now().plusYears(3));

        creditCardDto = CreditCardDto.builder()
                .id(1L)
                .maskedCardNumber("4111 **** **** 1111")
                .accountId(1L)
                .cardholderName("John Doe")
                .build();
    }

    // ── create ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("create: счёт проверен guard'ом (USER — свой, ADMIN — любой), событие несёт profileId владельца")
    void shouldCreateCreditCard() {
        when(cardAccessGuard.accountForOwnerOr(user, 1L, CardAccessGuard.ADMIN_ONLY)).thenReturn(account);
        when(creditCardRepository.countByAccountIdAndStatus(1L, CardStatus.ACTIVE)).thenReturn(2L);
        when(creditCardMapper.toEntity(request)).thenReturn(creditCard);
        when(cardNumberGenerator.generate(CardType.VISA)).thenReturn("4111111111111111");
        when(creditCardRepository.existsByCardNumber(any())).thenReturn(false);
        when(cvvHasher.hash("123")).thenReturn("hashed_cvv");
        when(creditCardRepository.save(any(CreditCard.class))).thenReturn(creditCard);
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        CreditCardDto result = creditCardService.create(user, request);

        assertNotNull(result);
        assertEquals(1L, result.getId());
        assertEquals("4111 **** **** 1111", result.getMaskedCardNumber());
        verify(creditCardRepository).save(any(CreditCard.class));
        verify(cardEventProducer).sendCardCreated(any(CreditCard.class), eq(OWNER_PROFILE));
    }

    @Test
    @DisplayName("create: чужой счёт — отказ guard'а уходит наружу, карта не сохраняется, события нет")
    void shouldNotCreateOnForeignAccount() {
        when(cardAccessGuard.accountForOwnerOr(user, 1L, CardAccessGuard.ADMIN_ONLY))
                .thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () -> creditCardService.create(user, request));

        verify(creditCardRepository, never()).save(any());
        verifyNoInteractions(cardEventProducer);
    }

    @Test
    @DisplayName("create: ADMIN и счёта нет → EntityNotFoundException")
    void shouldThrowWhenAccountNotFound() {
        when(cardAccessGuard.accountForOwnerOr(admin, 1L, CardAccessGuard.ADMIN_ONLY))
                .thenThrow(new EntityNotFoundException("Account not found: 1"));

        assertThrows(EntityNotFoundException.class, () -> creditCardService.create(admin, request));
        verify(creditCardRepository, never()).save(any());
    }

    @Test
    @DisplayName("create: лимит карт на счёт → ValidationException")
    void shouldThrowWhenMaxCardsLimitReached() {
        when(cardAccessGuard.accountForOwnerOr(user, 1L, CardAccessGuard.ADMIN_ONLY)).thenReturn(account);
        when(creditCardRepository.countByAccountIdAndStatus(1L, CardStatus.ACTIVE)).thenReturn(5L);

        assertThrows(ValidationException.class, () -> creditCardService.create(user, request));
        verify(creditCardRepository, never()).save(any());
    }

    // ── чтение ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("getById: через guard с ролями STAFF, владелец возвращается для аудита")
    void getById_returnsOwnerForAudit() {
        when(cardAccessGuard.cardForOwnerOr(user, 1L, CardAccessGuard.STAFF))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        Owned<CreditCardDto> result = creditCardService.getById(user, 1L);

        assertEquals(creditCardDto, result.value());
        assertEquals(OWNER_PROFILE, result.ownerProfileId());
    }

    @Test
    @DisplayName("getById: чужая/несуществующая карта — EntityNotFoundException от guard'а")
    void shouldThrowWhenCardNotFoundOnGet() {
        when(cardAccessGuard.cardForOwnerOr(user, 99L, CardAccessGuard.STAFF))
                .thenThrow(new EntityNotFoundException("Credit card not found: 99"));

        assertThrows(EntityNotFoundException.class, () -> creditCardService.getById(user, 99L));
    }

    @Test
    @DisplayName("getByAccountId: счёт через guard, карты счёта и владелец для аудита")
    void getByAccountId_returnsCardsAndOwner() {
        when(cardAccessGuard.accountForOwnerOr(user, 1L, CardAccessGuard.STAFF)).thenReturn(account);
        when(creditCardRepository.findByAccountId(1L)).thenReturn(List.of(creditCard));
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        Owned<List<CreditCardDto>> result = creditCardService.getByAccountId(user, 1L);

        assertEquals(List.of(creditCardDto), result.value());
        assertEquals(OWNER_PROFILE, result.ownerProfileId());
    }

    @Test
    @DisplayName("getByAccountId: чужой счёт — отказ guard'а, карты не читаются")
    void getByAccountId_foreignAccount_denied() {
        when(cardAccessGuard.accountForOwnerOr(user, 1L, CardAccessGuard.STAFF))
                .thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () -> creditCardService.getByAccountId(user, 1L));
        verifyNoInteractions(creditCardRepository);
    }

    @Test
    @DisplayName("getByProfileId: карты всех счетов клиента одним запросом")
    void getByProfileId_collectsCardsOfAllAccounts() {
        Account second = new Account();
        second.setId(2L);
        when(accountRepository.findAllByProfileId(OWNER_PROFILE)).thenReturn(List.of(account, second));
        when(creditCardRepository.findByAccountIdIn(List.of(1L, 2L))).thenReturn(List.of(creditCard));
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        assertEquals(List.of(creditCardDto), creditCardService.getByProfileId(OWNER_PROFILE));
    }

    @Test
    @DisplayName("getByProfileId: у клиента нет счетов → пустой список, в таблицу карт не ходим")
    void getByProfileId_noAccounts_empty() {
        when(accountRepository.findAllByProfileId(OWNER_PROFILE)).thenReturn(List.of());

        assertTrue(creditCardService.getByProfileId(OWNER_PROFILE).isEmpty());
        verifyNoInteractions(creditCardRepository);
    }

    // ── block / unblock ───────────────────────────────────────────────────────

    @Test
    @DisplayName("block: guard с STAFF, событие несёт profileId владельца")
    void shouldBlockCard() {
        when(cardAccessGuard.cardForOwnerOr(user, 1L, CardAccessGuard.STAFF))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));
        when(creditCardRepository.save(any(CreditCard.class))).thenReturn(creditCard);
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        CreditCardDto result = creditCardService.block(user, 1L);

        assertNotNull(result);
        assertEquals(CardStatus.BLOCKED, creditCard.getStatus());
        verify(creditCardRepository).save(any(CreditCard.class));
        verify(cardEventProducer).sendCardBlocked(any(CreditCard.class), eq(OWNER_PROFILE));
    }

    @Test
    @DisplayName("block: уже заблокированная карта → ValidationException, события нет")
    void shouldThrowWhenBlockingAlreadyBlockedCard() {
        creditCard.setStatus(CardStatus.BLOCKED);
        when(cardAccessGuard.cardForOwnerOr(user, 1L, CardAccessGuard.STAFF))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));

        assertThrows(ValidationException.class, () -> creditCardService.block(user, 1L));
        verify(creditCardRepository, never()).save(any());
        verifyNoInteractions(cardEventProducer);
    }

    @Test
    @DisplayName("unblock: guard только по ролям STAFF, событие несёт profileId владельца")
    void shouldUnblockCard() {
        creditCard.setStatus(CardStatus.BLOCKED);
        when(cardAccessGuard.cardForRoles(admin, 1L, CardAccessGuard.STAFF))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));
        when(creditCardRepository.save(any(CreditCard.class))).thenReturn(creditCard);
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        CreditCardDto result = creditCardService.unblock(admin, 1L);

        assertNotNull(result);
        assertEquals(CardStatus.ACTIVE, creditCard.getStatus());
        verify(cardEventProducer).sendCardUnblocked(any(CreditCard.class), eq(OWNER_PROFILE));
    }

    @Test
    @DisplayName("unblock: просроченная карта → ValidationException (→ 400), а не IllegalStateException (→ 500)")
    void unblockExpiredCard_isValidationError() {
        creditCard.setStatus(CardStatus.BLOCKED);
        creditCard.setExpiryDate(LocalDate.now().minusDays(1));
        when(cardAccessGuard.cardForRoles(admin, 1L, CardAccessGuard.STAFF))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));

        assertThrows(ValidationException.class, () -> creditCardService.unblock(admin, 1L));
        assertEquals(CardStatus.BLOCKED, creditCard.getStatus());
        verify(creditCardRepository, never()).save(any());
    }

    @Test
    @DisplayName("unblock: клиент — отказ guard'а 403, карта не меняется")
    void unblock_user_denied() {
        when(cardAccessGuard.cardForRoles(user, 1L, CardAccessGuard.STAFF))
                .thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () -> creditCardService.unblock(user, 1L));
        verify(creditCardRepository, never()).save(any());
    }

    // ── limit ─────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("updateLimit: guard с ADMIN_ONLY (USER — своя), лимиты обновлены, событие с profileId владельца")
    void updateLimit_ok() {
        UpdateCardLimitRequest limits = new UpdateCardLimitRequest();
        limits.setDailyLimit(new BigDecimal("500.00"));
        limits.setMonthlyLimit(new BigDecimal("5000.00"));
        when(cardAccessGuard.cardForOwnerOr(user, 1L, CardAccessGuard.ADMIN_ONLY))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));
        when(creditCardRepository.save(any(CreditCard.class))).thenReturn(creditCard);
        when(creditCardMapper.toDto(creditCard)).thenReturn(creditCardDto);

        creditCardService.updateLimit(user, 1L, limits);

        assertEquals(new BigDecimal("500.00"), creditCard.getDailyLimit());
        assertEquals(new BigDecimal("5000.00"), creditCard.getMonthlyLimit());
        verify(cardEventProducer).sendCardLimitChanged(any(CreditCard.class), eq(OWNER_PROFILE));
    }

    @Test
    @DisplayName("updateLimit: дневной лимит больше месячного → ValidationException")
    void updateLimit_dailyAboveMonthly() {
        UpdateCardLimitRequest limits = new UpdateCardLimitRequest();
        limits.setDailyLimit(new BigDecimal("900.00"));
        limits.setMonthlyLimit(new BigDecimal("100.00"));
        when(cardAccessGuard.cardForOwnerOr(user, 1L, CardAccessGuard.ADMIN_ONLY))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));

        assertThrows(ValidationException.class, () -> creditCardService.updateLimit(user, 1L, limits));
        verify(creditCardRepository, never()).save(any());
    }

    // ── delete ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("delete: guard только по роли ADMIN, карта удалена по id")
    void shouldDeleteCard() {
        when(cardAccessGuard.cardForRoles(admin, 1L, CardAccessGuard.ADMIN_ONLY))
                .thenReturn(new CardAccess(creditCard, OWNER_PROFILE));

        creditCardService.delete(admin, 1L);

        verify(creditCardRepository).deleteById(1L);
    }

    @Test
    @DisplayName("delete: карты нет — EntityNotFoundException от guard'а, ничего не удалено")
    void shouldThrowWhenDeletingNonExistentCard() {
        when(cardAccessGuard.cardForRoles(admin, 99L, CardAccessGuard.ADMIN_ONLY))
                .thenThrow(new EntityNotFoundException("Credit card not found: 99"));

        assertThrows(EntityNotFoundException.class, () -> creditCardService.delete(admin, 99L));
        verify(creditCardRepository, never()).deleteById(any());
    }
}
