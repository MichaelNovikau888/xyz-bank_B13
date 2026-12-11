package com.bank.account.service;

import com.bank.account.dto.CreateCreditCardRequest;
import com.bank.account.dto.CreditCardDto;
import com.bank.account.dto.UpdateCardLimitRequest;
import com.bank.security.BankPrincipal;

import java.util.List;

/**
 * Service interface for credit card operations (SPEC §2, блок B8).
 *
 * <p>Роль проверяет {@code @PreAuthorize} контроллера, владение — {@code CardAccessGuard} внутри методов,
 * принимающих {@link BankPrincipal}. Аудит доступа персонала вызывает контроллер по {@link Owned#ownerProfileId()}.
 */
public interface CreditCardService {

    /** Результат чтения и {@code profileId} владельца — для аудита доступа персонала (SPEC §4.4). */
    record Owned<T>(T value, Long ownerProfileId) {
    }

    /** USER — только на свой счёт (иначе 403), ADMIN — на любой. */
    CreditCardDto create(BankPrincipal principal, CreateCreditCardRequest request);

    /** USER — карта своего счёта (иначе 404), персонал — любая. */
    Owned<CreditCardDto> getById(BankPrincipal principal, Long id);

    /** USER — только если счёт свой (иначе 403), персонал — любой. */
    Owned<List<CreditCardDto>> getByAccountId(BankPrincipal principal, Long accountId);

    /** Все карты клиента. Право читать проверено до вызова ({@code @bankAccess.selfOrStaff}). */
    List<CreditCardDto> getByProfileId(long profileId);

    /** USER — своя карта, персонал — любая. */
    CreditCardDto block(BankPrincipal principal, Long id);

    /** Только OPERATOR/ADMIN. */
    CreditCardDto unblock(BankPrincipal principal, Long id);

    /** USER — своя карта, ADMIN — любая. */
    CreditCardDto updateLimit(BankPrincipal principal, Long id, UpdateCardLimitRequest request);

    /** Только ADMIN. */
    void delete(BankPrincipal principal, Long id);
}
