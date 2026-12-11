package com.bank.account.service;

import com.bank.account.dto.AccountDto;
import com.bank.account.dto.AccountPage;

import java.util.List;

public interface AccountService {
    AccountDto createNewAccount(AccountDto accountDto);

    AccountDto updateCurrentAccount(Long id, AccountDto accountDtoUpdated);

    void deleteAccount(Long id);

    AccountDto getAccountById(Long id);

    List<AccountDto> getAllAccounts();

    /** Счета клиента с данным {@code profileId} (B7). */
    List<AccountDto> getAccountsByProfileId(Long profileId);

    /**
     * Счёт по id в скоупе клиента (B7): чужой и несуществующий счёт дают одно и то же
     * {@code EntityNotFoundException} с одним и тем же сообщением.
     */
    AccountDto getAccountByIdForProfile(Long id, Long profileId);

    /**
     * Страница всех счетов, сортировка по {@code id} (B7).
     *
     * @throws IllegalArgumentException если {@code page < 0} или {@code size} вне диапазона 1..100
     */
    AccountPage getAccountsPage(int page, int size);
}



