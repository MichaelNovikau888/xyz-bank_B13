package com.bank.authorization.service;

import com.bank.authorization.dto.AuditDto;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.Audit;
import com.bank.authorization.entity.EntityType;
import com.bank.authorization.entity.OperationType;
import com.bank.authorization.mapper.AuditMapper;
import com.bank.authorization.repository.AuditRepository;
import com.bank.authorization.utils.JsonUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditServiceImpl implements AuditService {

    private static final String SYSTEM_USER = "SYSTEM";

    private final AuditRepository auditRepository;
    private final AuditMapper auditMapper;

    @Override
    @Transactional
    public void logUserCreation(UserDto userDto) {
        AuditDto auditDto = new AuditDto();
        auditDto.setEntityType(EntityType.USER.name());
        auditDto.setOperationType(OperationType.CREATE.name());
        auditDto.setCreatedBy(SYSTEM_USER);
        auditDto.setEntityJson(JsonUtils.toJson(userDto));
        auditDto.setCreatedAt(LocalDateTime.now());

        Audit audit = auditMapper.toEntity(auditDto);
        // Сохраняем entity_id чтобы UPDATE мог найти запись по индексу.
        audit.setEntityId(userDto.getId());
        auditRepository.save(audit);
    }

    /**
     * Обновляет запись аудита для существующего пользователя.
     *
     * <p><b>Было (OOM-риск):</b>
     * {@code auditRepository.findAll().stream().filter(audit -> pattern.matcher(audit.getEntityJson()).find())}
     * — загружало всю таблицу audit в память и выполняло regex-поиск по JSON.
     * При росте таблицы → OutOfMemoryError или таймаут.
     *
     * <p><b>Стало:</b> точечный запрос {@code WHERE entity_id = :userId} через индекс
     * {@code idx_audit_entity_id}. Сложность O(log N) вместо O(N).
     */
    @Override
    @Transactional
    public void logUserUpdate(Long userId, UserDto userDto) {
        auditRepository.findFirstByEntityId(userId)
                .ifPresentOrElse(
                        existingAudit -> {
                            existingAudit.setOperationType(OperationType.UPDATE.name());
                            existingAudit.setModifiedBy(SYSTEM_USER);
                            existingAudit.setModifiedAt(LocalDateTime.now());
                            existingAudit.setNewEntityJson(JsonUtils.toJson(userDto));
                            auditRepository.save(existingAudit);
                        },
                        () -> log.error("Не найдена запись аудита для пользователя с ID: {}", userId)
                );
    }

    @Override
    @Transactional
    public void logStaffAction(OperationType operation, Long userId, Object snapshot, String actor) {
        final String json = JsonUtils.toJson(snapshot);
        final LocalDateTime now = LocalDateTime.now();

        if (operation == OperationType.UPDATE) {
            final Optional<Audit> existing = auditRepository.findFirstByEntityId(userId);
            if (existing.isPresent()) {
                final Audit audit = existing.get();
                audit.setOperationType(OperationType.UPDATE.name());
                audit.setModifiedBy(actor);
                audit.setModifiedAt(now);
                audit.setNewEntityJson(json);
                auditRepository.save(audit);
                return;
            }
        }
        auditRepository.save(Audit.builder()
                .entityType(EntityType.USER.name())
                .operationType(operation.name())
                .createdBy(actor)
                .createdAt(now)
                .entityJson(json)
                .entityId(userId)
                .build());
    }

    @Override
    @Transactional
    public void save(AuditDto auditDto) {
        Audit audit = auditMapper.toEntity(auditDto);
        auditRepository.save(audit);
    }
}




