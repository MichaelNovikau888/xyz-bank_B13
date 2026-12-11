package com.bank.account.security;

import com.bank.account.entity.Account;
import com.bank.account.entity.CreditCard;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.repository.AccountRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.security.CardAccessGuard.CardAccess;
import com.bank.security.AccessDeniedException;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Юнит-тест {@link CardAccessGuard} (B8): единая точка проверки владения картой и счётом.
 * Роли и принципалы — настоящие {@code BankPrincipal}; репозитории — моки.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("CardAccessGuard — владение картой и счётом")
class CardAccessGuardTest {

    private static final long OWNER_PROFILE = 11L;
    private static final long OTHER_PROFILE = 22L;
    private static final long CARD_ID       = 100L;
    private static final long ACCOUNT_ID    = 200L;

    @Mock private CreditCardRepository creditCardRepository;
    @Mock private AccountRepository    accountRepository;

    private CardAccessGuard guard;

    private final BankPrincipal owner    = new BankPrincipal("u-11", OWNER_PROFILE, Set.of(Role.USER));
    private final BankPrincipal stranger = new BankPrincipal("u-22", OTHER_PROFILE, Set.of(Role.USER));
    private final BankPrincipal operator = new BankPrincipal("op-1", null, Set.of(Role.OPERATOR));
    private final BankPrincipal admin    = new BankPrincipal("adm-1", null, Set.of(Role.ADMIN));

    private CreditCard card;
    private Account    account;

    @BeforeEach
    void setUp() {
        guard = new CardAccessGuard(creditCardRepository, accountRepository);

        card = new CreditCard();
        card.setId(CARD_ID);
        card.setAccountId(ACCOUNT_ID);

        account = new Account();
        account.setId(ACCOUNT_ID);
        account.setProfileId(OWNER_PROFILE);
    }

    // ── cardForOwnerOr ────────────────────────────────────────────────────────

    @Test
    @DisplayName("cardForOwnerOr: владелец получает свою карту, ownerProfileId = его profileId")
    void card_owner_ok() {
        givenCardAndAccount();

        CardAccess access = guard.cardForOwnerOr(owner, CARD_ID, CardAccessGuard.STAFF);

        assertThat(access.card()).isSameAs(card);
        assertThat(access.ownerProfileId()).isEqualTo(OWNER_PROFILE);
    }

    @Test
    @DisplayName("cardForOwnerOr: чужой клиент → 404 (EntityNotFound), как и для несуществующей карты")
    void card_stranger_notFound_sameAsMissing() {
        givenCardAndAccount();
        when(creditCardRepository.findById(999L)).thenReturn(Optional.empty());

        Throwable foreign = org.assertj.core.api.Assertions.catchThrowable(
                () -> guard.cardForOwnerOr(stranger, CARD_ID, CardAccessGuard.STAFF));
        Throwable missing = org.assertj.core.api.Assertions.catchThrowable(
                () -> guard.cardForOwnerOr(stranger, 999L, CardAccessGuard.STAFF));

        assertThat(foreign).isInstanceOf(EntityNotFoundException.class)
                .hasMessage("Credit card not found: " + CARD_ID);
        assertThat(missing).isInstanceOf(EntityNotFoundException.class)
                .hasMessage("Credit card not found: 999");
    }

    @Test
    @DisplayName("cardForOwnerOr: OPERATOR и ADMIN получают любую карту и видят владельца для аудита")
    void card_staff_anyCard() {
        givenCardAndAccount();

        assertThat(guard.cardForOwnerOr(operator, CARD_ID, CardAccessGuard.STAFF).ownerProfileId())
                .isEqualTo(OWNER_PROFILE);
        assertThat(guard.cardForOwnerOr(admin, CARD_ID, CardAccessGuard.STAFF).ownerProfileId())
                .isEqualTo(OWNER_PROFILE);
    }

    @Test
    @DisplayName("cardForOwnerOr: OPERATOR при ADMIN_ONLY не владелец → 404 (роль оператора здесь ничего не даёт)")
    void card_operatorWithAdminOnly_notFound() {
        givenCardAndAccount();

        assertThatThrownBy(() -> guard.cardForOwnerOr(operator, CARD_ID, CardAccessGuard.ADMIN_ONLY))
                .isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    @DisplayName("cardForOwnerOr: счёт карты не найден → ownerProfileId = null (для staff), клиент отклонён")
    void card_accountMissing() {
        when(creditCardRepository.findById(CARD_ID)).thenReturn(Optional.of(card));
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThat(guard.cardForOwnerOr(admin, CARD_ID, CardAccessGuard.STAFF).ownerProfileId()).isNull();
        assertThatThrownBy(() -> guard.cardForOwnerOr(owner, CARD_ID, CardAccessGuard.STAFF))
                .isInstanceOf(EntityNotFoundException.class);
    }

    // ── cardForRoles ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("cardForRoles: клиент (даже владелец) → 403 и БД не трогаем")
    void cardForRoles_user_denied_noDbAccess() {
        assertThatThrownBy(() -> guard.cardForRoles(owner, CARD_ID, CardAccessGuard.STAFF))
                .isInstanceOf(AccessDeniedException.class);

        verifyNoInteractions(creditCardRepository, accountRepository);
    }

    @Test
    @DisplayName("cardForRoles: OPERATOR при ADMIN_ONLY → 403; ADMIN → карта; OPERATOR при STAFF → карта")
    void cardForRoles_byRole() {
        assertThatThrownBy(() -> guard.cardForRoles(operator, CARD_ID, CardAccessGuard.ADMIN_ONLY))
                .isInstanceOf(AccessDeniedException.class);

        givenCardAndAccount();
        assertThat(guard.cardForRoles(admin, CARD_ID, CardAccessGuard.ADMIN_ONLY).card()).isSameAs(card);
        assertThat(guard.cardForRoles(operator, CARD_ID, CardAccessGuard.STAFF).card()).isSameAs(card);
    }

    @Test
    @DisplayName("cardForRoles: подходящая роль, но карты нет → 404")
    void cardForRoles_missingCard_notFound() {
        when(creditCardRepository.findById(CARD_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> guard.cardForRoles(admin, CARD_ID, CardAccessGuard.ADMIN_ONLY))
                .isInstanceOf(EntityNotFoundException.class);
    }

    // ── accountForOwnerOr ─────────────────────────────────────────────────────

    @Test
    @DisplayName("accountForOwnerOr: владелец → свой счёт")
    void account_owner_ok() {
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

        assertThat(guard.accountForOwnerOr(owner, ACCOUNT_ID, CardAccessGuard.STAFF)).isSameAs(account);
    }

    @Test
    @DisplayName("accountForOwnerOr: чужой клиент → 403")
    void account_stranger_denied() {
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> guard.accountForOwnerOr(stranger, ACCOUNT_ID, CardAccessGuard.STAFF))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("accountForOwnerOr: несуществующий счёт у клиента → тоже 403 (не раскрываем существование)")
    void account_missing_forUser_denied() {
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> guard.accountForOwnerOr(owner, ACCOUNT_ID, CardAccessGuard.STAFF))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("accountForOwnerOr: персонал получает любой счёт; несуществующий → 404")
    void account_staff() {
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
        when(accountRepository.findById(999L)).thenReturn(Optional.empty());

        assertThat(guard.accountForOwnerOr(operator, ACCOUNT_ID, CardAccessGuard.STAFF)).isSameAs(account);
        assertThatThrownBy(() -> guard.accountForOwnerOr(admin, 999L, CardAccessGuard.STAFF))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessage("Account not found: 999");
    }

    @Test
    @DisplayName("accountForOwnerOr: OPERATOR при ADMIN_ONLY чужой счёт не получает → 403")
    void account_operatorWithAdminOnly_denied() {
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));

        assertThatThrownBy(() -> guard.accountForOwnerOr(operator, ACCOUNT_ID, CardAccessGuard.ADMIN_ONLY))
                .isInstanceOf(AccessDeniedException.class);
    }

    private void givenCardAndAccount() {
        when(creditCardRepository.findById(CARD_ID)).thenReturn(Optional.of(card));
        when(accountRepository.findById(ACCOUNT_ID)).thenReturn(Optional.of(account));
    }
}
