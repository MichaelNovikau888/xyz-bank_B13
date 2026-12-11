package com.bank.transfer.service;

import com.bank.transfer.dto.AccountTransferDto;
import com.bank.transfer.dto.AuditDto;
import com.bank.transfer.dto.CardTransferDto;
import com.bank.transfer.dto.PhoneTransferDto;
import com.bank.transfer.entity.Audit;
import com.bank.transfer.enums.EntityType;
import com.bank.transfer.enums.OperationType;
import com.bank.transfer.mapper.AuditMapper;
import com.bank.transfer.outbox.AuditOutboxHelper;
import com.bank.transfer.outbox.HistoryOutboxHelper;
import com.bank.transfer.repository.AuditRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Реализация сервиса аудита для transfer-service.
 *
 * <p><b>Архитектурные изменения v28:</b>
 * Добавлен {@link AuditOutboxHelper} для публикации аудит-событий в {@code audit.logs}.
 * Теперь каждый аудит-метод выполняет три действия в одной транзакции:
 * <ol>
 *   <li>Сохраняет запись в таблицу {@code audit}</li>
 *   <li>Ставит событие в {@code outbox_events} → {@code transfer.events} (для history-service)</li>
 *   <li>Ставит событие в {@code outbox_events} → {@code audit.logs} (централизованный аудит)</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AuditServiceImpl implements AuditService {

    private final AuditRepository auditRepository;
    private final AuditMapper auditMapper;
    private final ObjectMapper objectMapper;
    private final HistoryOutboxHelper historyOutboxHelper;
    private final AuditOutboxHelper auditOutboxHelper;

    @Override
    @Transactional(readOnly = true)
    public List<AuditDto> getAuditHistory() {
        return auditRepository.findAll()
                .stream()
                .map(auditMapper::toDto)
                .toList();
    }

    @Override
    @Transactional
    public void auditAccountTransfer(AccountTransferDto dto) {
        Audit audit = saveAudit(EntityType.ACCOUNT_TRANSFER, dto);
        AuditDto auditDto = auditMapper.toDto(audit);
        log.info("Audit recorded for account transfer: accountNumber={}", dto.getAccountNumber());

        // history-service — топик transfer.events
        historyOutboxHelper.enqueueTransferEvent(
                String.valueOf(audit.getId()),
                "AccountTransferCreated",
                auditDto);

        // централизованный аудит — топик audit.logs
        auditOutboxHelper.enqueueAuditEvent(
                String.valueOf(audit.getId()),
                "AccountTransferAudited",
                auditDto);
    }

    @Override
    @Transactional
    public void auditCardTransfer(CardTransferDto dto) {
        Audit audit = saveAudit(EntityType.CARD_TRANSFER, dto);
        AuditDto auditDto = auditMapper.toDto(audit);
        log.info("Audit recorded for card transfer: cardNumber={}", dto.getCardNumber());

        historyOutboxHelper.enqueueTransferEvent(
                String.valueOf(audit.getId()),
                "CardTransferCreated",
                auditDto);

        auditOutboxHelper.enqueueAuditEvent(
                String.valueOf(audit.getId()),
                "CardTransferAudited",
                auditDto);
    }

    @Override
    @Transactional
    public void auditPhoneTransfer(PhoneTransferDto dto) {
        Audit audit = saveAudit(EntityType.PHONE_TRANSFER, dto);
        AuditDto auditDto = auditMapper.toDto(audit);
        log.info("Audit recorded for phone transfer: phoneNumber={}", dto.getPhoneNumber());

        historyOutboxHelper.enqueueTransferEvent(
                String.valueOf(audit.getId()),
                "PhoneTransferCreated",
                auditDto);

        auditOutboxHelper.enqueueAuditEvent(
                String.valueOf(audit.getId()),
                "PhoneTransferAudited",
                auditDto);
    }

    private Audit saveAudit(EntityType entityType, Object entity) {
        AuditDto auditDto = new AuditDto();
        auditDto.setEntityType(entityType);
        auditDto.setOperationType(OperationType.CREATE);
        auditDto.setCreatedBy("system");
        auditDto.setCreatedAt(LocalDateTime.now());
        auditDto.setModifiedBy(null);
        auditDto.setModifiedAt(null);
        auditDto.setNewEntityJson(null);
        try {
            auditDto.setEntityJson(objectMapper.writeValueAsString(entity));
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize entity to JSON for audit: entityType={}", entityType, e);
            auditDto.setEntityJson("{}");
        }
        Audit audit = auditMapper.toEntity(auditDto);
        auditRepository.save(audit);
        return audit;
    }
}


