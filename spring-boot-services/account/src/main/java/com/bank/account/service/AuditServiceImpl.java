/*package com.bank.account.service;

import com.bank.account.enums.OperationType;
import com.bank.account.dto.AccountDto;
import com.bank.account.dto.AuditDto;
import com.bank.account.entity.Audit;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.exception.custom_exceptions.JsonProcessingException;
import com.bank.account.mapper.AuditMapper;
import com.bank.account.outbox.AuditOutboxHelper;
import com.bank.account.repository.AuditRepository;
import com.bank.account.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {

    @Value("${audit.entity-type}")
    private String entityType;

    @Value("${audit.default-user}")
    private String currentUser;

    private final AuditRepository auditRepository;
    private final AuditMapper auditMapper;

    @Override
    @Transactional
    public AuditDto createAudit(Object result) throws JsonProcessingException {
        final AccountDto accountDto = (AccountDto) result;
        try {
            final String entityJson = JsonUtils.convertToJson(accountDto);

            final AuditDto auditDto = AuditDto.builder()
                    .entityType(entityType)
                    .operationType(OperationType.CREATE.name())
                    .createdBy(currentUser)
                    .modifiedBy(null)
                    .createdAt(new Timestamp(System.currentTimeMillis()))
                    .modifiedAt(null)
                    .newEntityJson(null)
                    .entityJson(entityJson)
                    .build();
            final Audit audit = auditRepository.save(auditMapper.toAudit(auditDto));

            log.info("Audit log successfully saved: {}", audit);
            return auditDto;
        } catch (JsonProcessingException e) {
            log.error("Failed to convert account to JSON for audit. Account ID: {}",
                    accountDto.getId(), e);
            throw new JsonProcessingException(
                    String.format("Failed to create audit for account %d due to JSON processing error",
                            accountDto.getId()), e);
        }
    }

    @Override
    @Transactional
    public AuditDto updateAudit(Object result) throws JsonProcessingException {
        final AccountDto accountDto = (AccountDto) result;
        try {
            final String newEntityJson = JsonUtils.convertToJson(accountDto);
            final Long accountId = accountDto.getId();
            final AuditDto oldAuditDto = getAuditByEntityId(accountId);
            final String oldEntityJson = Optional.ofNullable(oldAuditDto.getNewEntityJson())
                    .orElse(oldAuditDto.getEntityJson());
            final AuditDto auditDto = AuditDto.builder()
                    .entityType(oldAuditDto.getEntityType())
                    .operationType(OperationType.UPDATE.name())
                    .createdBy(oldAuditDto.getCreatedBy())
                    .modifiedBy(currentUser)
                    .createdAt(oldAuditDto.getCreatedAt())
                    .modifiedAt(new Timestamp(System.currentTimeMillis()))
                    .newEntityJson(newEntityJson)
                    .entityJson(oldEntityJson)
                    .build();

            auditRepository.save(auditMapper.toAudit(auditDto));
            log.info("Audit log successfully updated: {}", auditDto);
            return auditDto;
        }  catch (JsonProcessingException e) {
            final String errorMessage = "Failed to convert account to JSON for audit.";
            log.error(errorMessage + " Account ID: {}", accountDto.getId(), e);
            throw new JsonProcessingException(errorMessage, e);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AuditDto getAuditByEntityId(Long entityIdFromCurrentAccount) {
        try {
            final String searchPattern = "\"id\"\\s*:\\s*" + entityIdFromCurrentAccount + "\\b";
            final Pattern pattern = Pattern.compile(searchPattern);
            final List<Audit> auditList = auditRepository.findAll()
                    .stream()
                    .filter(audit -> pattern.matcher(audit.getEntityJson()).find())
                    .toList();

            if (auditList.isEmpty()) {
                throw new EntityNotFoundException("Audit not found for entity ID: " +
                        entityIdFromCurrentAccount);
            }

            if (auditList.size() == 1) {
                return auditMapper.toAuditDto(auditList.get(0));
            }

            return auditList.stream()
                    .filter(audit -> audit.getModifiedAt() != null)
                    .max(Comparator.comparing(Audit::getModifiedAt))
                    .map(auditMapper::toAuditDto)
                    .orElseThrow(() -> new EntityNotFoundException(
                            "No modified audit records found for entity ID: " + entityIdFromCurrentAccount
                    ));
        } catch (Exception e) {
            log.error("Failed to retrieve audit for entity ID: {}", entityIdFromCurrentAccount, e);
            throw e;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditDto> getAllAudits() {
        final List<AuditDto> resultAuditDtoList = auditRepository.findAll()
                .stream()
                .map(auditMapper::toAuditDto)
                .toList();

        log.info("Successfully retrieved all audits");
        return resultAuditDtoList;
    }
}*/

//v28

package com.bank.account.service;

import com.bank.account.dto.AccountDto;
import com.bank.account.dto.AuditDto;
import com.bank.account.entity.Audit;
import com.bank.account.enums.OperationType;
import com.bank.account.exception.custom_exceptions.EntityNotFoundException;
import com.bank.account.exception.custom_exceptions.JsonProcessingException;
import com.bank.account.mapper.AuditMapper;
import com.bank.account.outbox.AuditOutboxHelper;
import com.bank.account.repository.AuditRepository;
import com.bank.account.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * Реализация сервиса аудита для account-service.
 *
 * <p><b>Архитектурные изменения v28:</b>
 * <ul>
 *   <li>Аудит-события больше не публикуются в Kafka напрямую через {@code AuditProducer}.
 *       Вместо этого используется {@link AuditOutboxHelper} — запись идёт в {@code outbox_events}
 *       в той же транзакции. {@code OutboxRelayScheduler} публикует событие когда брокер доступен.</li>
 *   <li>Устранён OOM-баг в {@code getAuditByEntityId}: вместо {@code findAll() + regex}
 *       используется точечный запрос {@code findFirstByEntityId(id)} через индекс.</li>
 *   <li>{@code AuditConsumer} и {@code AuditProducer} удалены — Kafka round-trip
 *       внутри одного сервиса был антипаттерном.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {

    @Value("${audit.entity-type}")
    private String entityType;

    @Value("${audit.default-user}")
    private String currentUser;

    private final AuditRepository auditRepository;
    private final AuditMapper auditMapper;
    private final AuditOutboxHelper auditOutboxHelper;

    @Override
    @Transactional
    public AuditDto createAudit(Object result) throws JsonProcessingException {
        final AccountDto accountDto = (AccountDto) result;
        try {
            final String entityJson = JsonUtils.convertToJson(accountDto);

            final AuditDto auditDto = AuditDto.builder()
                    .entityType(entityType)
                    .entityId(accountDto.getId())
                    .operationType(OperationType.CREATE.name())
                    .createdBy(currentUser)
                    .modifiedBy(null)
                    .createdAt(new Timestamp(System.currentTimeMillis()))
                    .modifiedAt(null)
                    .newEntityJson(null)
                    .entityJson(entityJson)
                    .build();

            final Audit audit =auditRepository.save( auditMapper.toAudit(auditDto));

            // Отправка через Outbox (атомарно с сохранением аудита)
            auditOutboxHelper.enqueueAuditCreated(
                    String.valueOf(accountDto.getId()),
                    auditMapper.toAuditDto(audit));

            log.info("Audit log saved and enqueued to outbox for account id={}", accountDto.getId());
            return auditMapper.toAuditDto(audit);

        } catch (JsonProcessingException e) {
            log.error("Failed to convert account to JSON for audit. Account ID: {}",
                    accountDto.getId(), e);
            throw new JsonProcessingException(
                    String.format("Failed to create audit for account %d due to JSON processing error",
                            accountDto.getId()), e);
        }
    }

    @Override
    @Transactional
    public AuditDto updateAudit(Object result) throws JsonProcessingException {
        final AccountDto accountDto = (AccountDto) result;
        try {
            final String newEntityJson = JsonUtils.convertToJson(accountDto);
            final Long accountId = accountDto.getId();

            // Точечный запрос через entity_id — O(log N), без OOM
            final Audit existingAudit = auditRepository.findFirstByEntityId(accountId)
                    .orElseThrow(() -> new EntityNotFoundException(
                            "Audit not found for account ID: " + accountId));

            final String oldEntityJson = Optional.ofNullable(existingAudit.getNewEntityJson())
                    .orElse(existingAudit.getEntityJson());

            existingAudit.setOperationType(OperationType.UPDATE.name());
            existingAudit.setModifiedBy(currentUser);
            existingAudit.setModifiedAt(new Timestamp(System.currentTimeMillis()));
            existingAudit.setNewEntityJson(newEntityJson);
            existingAudit.setEntityJson(oldEntityJson);
            auditRepository.save(existingAudit);

            final AuditDto auditDto = auditMapper.toAuditDto(existingAudit);

            // Отправка через Outbox (атомарно с сохранением аудита)
            auditOutboxHelper.enqueueAuditUpdated(String.valueOf(accountId), auditDto);

            log.info("Audit log updated and enqueued to outbox for account id={}", accountId);
            return auditDto;

        } catch (JsonProcessingException e) {
            final String errorMessage = "Failed to convert account to JSON for audit.";
            log.error("{} Account ID: {}", errorMessage, accountDto.getId(), e);
            throw new JsonProcessingException(errorMessage, e);
        }
    }

    /**
     * Возвращает запись аудита для сущности по её entity_id.
     *
     * <p><b>Было (OOM-риск):</b> {@code findAll().stream().filter(regex)} — O(N) по всей таблице.<br>
     * <b>Стало:</b> {@code findFirstByEntityId(id)} через индекс — O(log N).
     */
    @Override
    @Transactional(readOnly = true)
    public AuditDto getAuditByEntityId(Long entityId) {
        return auditRepository.findFirstByEntityId(entityId)
                .map(auditMapper::toAuditDto)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Audit not found for entity ID: " + entityId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditDto> getAllAudits() {
        final List<AuditDto> result = auditRepository.findAll()
                .stream()
                .map(auditMapper::toAuditDto)
                .toList();
        log.info("Successfully retrieved all audits, count={}", result.size());
        return result;
    }
}



