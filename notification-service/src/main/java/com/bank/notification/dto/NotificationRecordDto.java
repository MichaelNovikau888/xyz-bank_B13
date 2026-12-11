package com.bank.notification.dto;

import com.bank.notification.entity.NotificationRecord;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * DTO записи об уведомлении клиента по операции.
 * Используется в GET /api/v1/notifications/{clientId}.
 */
@Schema(description = "Запись об уведомлении клиента по операции")
public class NotificationRecordDto {

    @Schema(description = "ID записи уведомления", example = "1001")
    public Long id;

    @Schema(description = "ID платежа или перевода", example = "5042")
    public Long paymentId;

    @Schema(description = "Финальный статус операции", example = "COMPLETED",
            enumeration = {"COMPLETED", "FAILED", "CANCELLED", "BLOCKED"})
    public String finalStatus;

    @Schema(description = "Сумма операции", example = "1500.00")
    public BigDecimal amount;

    @Schema(description = "Валюта (ISO 4217)", example = "RUB")
    public String currency;

    @Schema(description = "Счёт получателя", example = "40817810000000001234")
    public String recipientAccount;

    @Schema(description = "Причина (для FAILED/CANCELLED/BLOCKED)", example = "Insufficient funds")
    public String reason;

    @Schema(description = "Дата и время уведомления", example = "2024-04-15T14:23:00")
    public LocalDateTime notifiedAt;

    public static NotificationRecordDto from(NotificationRecord r) {
        NotificationRecordDto dto = new NotificationRecordDto();
        dto.id               = r.getId();
        dto.paymentId        = r.getPaymentId();
        dto.finalStatus      = r.getFinalStatus();
        dto.amount           = r.getAmount();
        dto.currency         = r.getCurrency();
        dto.recipientAccount = r.getRecipientAccount();
        dto.reason           = r.getReason();
        dto.notifiedAt       = r.getNotifiedAt();
        return dto;
    }
}


