package com.bank.transfer.aspect;

import com.bank.transfer.dto.AccountTransferDto;
import com.bank.transfer.dto.CardTransferDto;
import com.bank.transfer.dto.PhoneTransferDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

/**
 * Unit tests for {@link AuditAspect}.
 * The aspect contains only logging; tests verify that advice methods
 * accept the correct DTO types without throwing exceptions.
 */
@ExtendWith(MockitoExtension.class)
class AuditAspectTest {

    @InjectMocks
    private AuditAspect auditAspect;

    @Test
    void logAccountTransferSaved_doesNotThrow() {
        AccountTransferDto dto = new AccountTransferDto();
        dto.setAccountNumber("40817810000000000001");
        dto.setAmount(BigDecimal.valueOf(5000));

        // Should execute logging without throwing
        auditAspect.logAccountTransferSaved(dto);
    }

    @Test
    void logCardTransferSaved_doesNotThrow() {
        CardTransferDto dto = new CardTransferDto();
        dto.setCardNumber("4111111111111111");
        dto.setAmount(BigDecimal.valueOf(1500));

        auditAspect.logCardTransferSaved(dto);
    }

    @Test
    void logPhoneTransferSaved_doesNotThrow() {
        PhoneTransferDto dto = new PhoneTransferDto();
        dto.setPhoneNumber("+79161234567");
        dto.setAmount(BigDecimal.valueOf(3000));

        auditAspect.logPhoneTransferSaved(dto);
    }

    @Test
    void logAccountTransferSaved_withNullFields_doesNotThrow() {
        AccountTransferDto dto = new AccountTransferDto();
        // accountNumber and amount are null — Slf4j should handle gracefully
        auditAspect.logAccountTransferSaved(dto);
    }
}


