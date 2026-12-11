package com.bank.antifraud.service;

import com.bank.antifraud.dto.SuspiciousAccountTransferDto;
import com.bank.antifraud.dto.SuspiciousCardTransferDto;
import com.bank.antifraud.dto.SuspiciousPhoneTransferDto;

import java.math.BigDecimal;

public interface SuspiciousTransferService {
    SuspiciousCardTransferDto analyzeCardTransfer(BigDecimal amount, Long transfer_id);

    SuspiciousPhoneTransferDto analyzePhoneTransfer(BigDecimal amount, Long transfer_id);

    SuspiciousAccountTransferDto analyzeAccountTransfer(BigDecimal amount, Long transfer_id);

    SuspiciousPhoneTransferDto getPhoneTransfer(Long id);

    SuspiciousCardTransferDto getCardTransfer(Long id);

    SuspiciousAccountTransferDto getAccountTransfer(Long id);

    void deletePhoneSuspiciousTransfer(Long id);

    void deleteCardSuspiciousTransfer(Long id);

    void deleteAccountSuspiciousTransfer(Long id);
}

