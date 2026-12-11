package com.bank.account.repository;

import com.bank.account.entity.Account;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {
    Account findAccountByAccountNumber(@NotNull String accountNumber);

    Account findAccountByBankDetailsId(@NotNull Long bankDetailsId);

    Account findAccountById(@NotNull Long id);
    
    boolean existsAccountByAccountNumber(@NotNull String accountNumber);

    boolean existsAccountByBankDetailsId(@NotNull Long bankDetailsId);

    /** Счета одного клиента (B7, чтение по {@code profileId}). */
    List<Account> findAllByProfileId(Long profileId);

    /**
     * Счёт по id в скоупе клиента (B7, D5): чужой счёт не находится так же, как несуществующий,
     * поэтому существование чужого объекта не раскрывается.
     */
    Optional<Account> findByIdAndProfileId(Long id, Long profileId);
}



