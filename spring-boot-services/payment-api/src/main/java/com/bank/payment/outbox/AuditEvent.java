package com.bank.payment.outbox;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * DTO аудит-события платежа, публикуемого в топик {@code audit.logs}.
 *
 * <p>Содержит только то, что нужно для аудита: кто, что, когда, сколько.
 * Номер получателя намеренно не маскируется — аудит-лог доступен только
 * внутри периметра (не внешний API).
 */
public record AuditEvent(
        String entityType,
        String operationType,
        String createdBy,
        Long paymentId,
        String clientId,
        String recipientAccount,
        BigDecimal amount,
        String currency,
        String status,
        LocalDateTime createdAt
) {
}


