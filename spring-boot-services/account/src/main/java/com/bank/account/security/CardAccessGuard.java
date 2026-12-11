package com.bank.account.security;

import com.bank.account.entity.Account;
import com.bank.account.entity.CreditCard;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.repository.AccountRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.security.AccessDeniedException;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Единая точка проверки владения картой и счётом (SPEC §2, блок B8).
 *
 * <p>Две разные проверки лежат в разных слоях. <b>Роль</b> («может ли такая роль вообще звать метод») —
 * {@code @PreAuthorize} на контроллере. <b>Владение</b> («принадлежит ли эта карта/этот счёт клиенту из токена»)
 * — здесь: владелец определяется цепочкой карта → счёт → {@code profileId}, её приходится загружать из БД.
 * Все методы {@code CreditCardService} проходят через этот класс, в сервисе нет собственных {@code if}-ов
 * на владение.
 *
 * <p>Правила отказа:
 * <ul>
 *   <li>карта по id: чужая и несуществующая неотличимы — {@code 404} (существование чужой карты не раскрываем);</li>
 *   <li>счёт по id: чужой и несуществующий — одинаково {@code 403} для клиента; {@code 404} получает только
 *       субъект с «сквозной» ролью (персонал/ADMIN), которому существование не секрет;</li>
 *   <li>метод только для ролей, а субъект ни одной не имеет, — {@code 403} (вторая линия обороны после
 *       {@code @PreAuthorize}).</li>
 * </ul>
 *
 * <p>Аудит доступа персонала (SPEC §4.4) здесь НЕ пишется: чтение идёт в {@code @Transactional(readOnly = true)},
 * а запись в outbox внутри такой транзакции не сохранилась бы. Владельца для аудита возвращает
 * {@link CardAccess#ownerProfileId()}, аудит вызывает контроллер ({@code bankAccess.auditIfStaff}) — как в
 * {@code AccountController}.
 */
@Component
@RequiredArgsConstructor
public class CardAccessGuard {

    /** Операционист и администратор. */
    public static final Set<Role> STAFF =
            Collections.unmodifiableSet(EnumSet.of(Role.OPERATOR, Role.ADMIN));

    /** Только администратор. */
    public static final Set<Role> ADMIN_ONLY =
            Collections.unmodifiableSet(EnumSet.of(Role.ADMIN));

    private static final String ACCESS_DENIED = "Access denied";

    private final CreditCardRepository creditCardRepository;
    private final AccountRepository accountRepository;

    /** Загруженная карта и {@code profileId} владельца её счёта ({@code null}, если счёт не найден). */
    public record CardAccess(CreditCard card, Long ownerProfileId) {
    }

    /**
     * Карта для субъекта с ролью из {@code anyCardRoles} (любая карта) или для её владельца.
     * Чужая карта и несуществующая — одинаково {@code 404}.
     */
    public CardAccess cardForOwnerOr(BankPrincipal principal, Long cardId, Set<Role> anyCardRoles) {
        CreditCard card = loadCard(cardId);
        Long owner = ownerOf(card);
        if (hasAnyRole(principal, anyCardRoles) || isOwner(principal, owner)) {
            return new CardAccess(card, owner);
        }
        throw cardNotFound(cardId);
    }

    /**
     * Карта для метода, закрытого по роли: владение здесь ничего не даёт (разблокировка, удаление).
     * Нет подходящей роли — {@code 403}.
     */
    public CardAccess cardForRoles(BankPrincipal principal, Long cardId, Set<Role> roles) {
        if (!hasAnyRole(principal, roles)) {
            throw new AccessDeniedException(ACCESS_DENIED);
        }
        CreditCard card = loadCard(cardId);
        return new CardAccess(card, ownerOf(card));
    }

    /**
     * Счёт для субъекта с ролью из {@code anyAccountRoles} (любой счёт, нет такого — {@code 404}) или для
     * его владельца. Чужой или несуществующий счёт у клиента — одинаково {@code 403}.
     */
    public Account accountForOwnerOr(BankPrincipal principal, Long accountId, Set<Role> anyAccountRoles) {
        if (hasAnyRole(principal, anyAccountRoles)) {
            return accountRepository.findById(accountId)
                    .orElseThrow(() -> new EntityNotFoundException("Account not found: " + accountId));
        }
        return accountRepository.findById(accountId)
                .filter(account -> isOwner(principal, account.getProfileId()))
                .orElseThrow(() -> new AccessDeniedException(ACCESS_DENIED));
    }

    private CreditCard loadCard(Long cardId) {
        return creditCardRepository.findById(cardId).orElseThrow(() -> cardNotFound(cardId));
    }

    private Long ownerOf(CreditCard card) {
        return accountRepository.findById(card.getAccountId()).map(Account::getProfileId).orElse(null);
    }

    private static EntityNotFoundException cardNotFound(Long cardId) {
        return new EntityNotFoundException("Credit card not found: " + cardId);
    }

    private static boolean hasAnyRole(BankPrincipal principal, Set<Role> roles) {
        return roles.stream().anyMatch(principal::hasRole);
    }

    private static boolean isOwner(BankPrincipal principal, Long ownerProfileId) {
        return principal.profileId() != null && principal.profileId().equals(ownerProfileId);
    }
}
