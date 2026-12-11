package com.bank.profile.service.impl;

import com.bank.profile.entity.Audit;
import com.bank.profile.mapper.AuditMapper;
import com.bank.profile.outbox.AuditOutboxHelper;
import com.bank.profile.repository.AuditRepository;
import com.bank.profile.service.AuditService;
import com.bank.profile.util.audit.EntityType;
import com.bank.profile.util.audit.OperationType;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Реализация сервиса аудита для profile-service (Quarkus).
 *
 * <p><b>Архитектурные изменения v28:</b>
 * <ul>
 *   <li>Убран прямой вызов {@code AuditProducer.sendAudit()} — он отправлял в Kafka
 *       через SmallRye Emitter без гарантии доставки при недоступности брокера.</li>
 *   <li>Добавлен {@link AuditOutboxHelper}: аудит-событие сохраняется в {@code outbox_events}
 *       в той же транзакции. {@link com.bank.profile.outbox.OutboxRelayScheduler}
 *       публикует событие когда брокер доступен (at-least-once).</li>
 * </ul>
 *
 * <p>В Spring propagation = REQUIRES_NEW давал новую транзакцию независимо от вызывающей.
 * В Quarkus/Jakarta эквивалент — {@code @Transactional(Transactional.TxType.REQUIRES_NEW)}.
 */
@ApplicationScoped
public class AuditServiceImpl implements AuditService {

    private static final Logger log = Logger.getLogger(AuditServiceImpl.class);

    @Inject
    AuditRepository auditRepository;

    @Inject
    AuditOutboxHelper auditOutboxHelper;

    @Inject
    AuditMapper auditMapper;

    @Inject
    ObjectMapper objectMapper;

    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void createAudit(Object value) {
        String json;
        try {
            json = objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize entity for audit", e);
        }

        String entityTypeName;
        try {
            entityTypeName = EntityType.valueOf(value.getClass().getSimpleName()).toString();
        } catch (IllegalArgumentException e) {
            log.warnf("Unknown EntityType for class=%s, using None", value.getClass().getSimpleName());
            entityTypeName = EntityType.None.toString();
        }

        Audit entity = new Audit(
                null,
                entityTypeName,
                OperationType.Create.toString(),
                "user",
                null,
                LocalDateTime.now(),
                null,
                null,
                json
        );
        auditRepository.persist(entity);

        // Атомарно с persist: кладём в Outbox вместо прямого AuditProducer
        auditOutboxHelper.enqueue(
                entity.getId() != null ? entity.getId().toString() : "unknown",
                "AuditCreated",
                auditMapper.toDto(entity));

        log.infof("Audit CREATE: entityType=%s", entity.getEntityType());
    }

    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void updateAudit(Object value) {
        String json;
        try {
            json = objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize entity for audit", e);
        }

        Pattern pattern = Pattern.compile("(\"id\":-?\\d+,)", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(json);
        if (!matcher.find()) return;
        String idFragment = matcher.group(1);

        String entityTypeForUpdate;
        try {
            entityTypeForUpdate = EntityType.valueOf(value.getClass().getSimpleName()).toString();
        } catch (IllegalArgumentException e) {
            log.warnf("Unknown EntityType for class=%s, skipping audit update",
                    value.getClass().getSimpleName());
            return;
        }

        auditRepository.findByEntityTypeAndEntityJsonContains(entityTypeForUpdate, idFragment)
                .ifPresent(audit -> {
                    audit.setModifiedBy("user");
                    audit.setModifiedAt(LocalDateTime.now());
                    audit.setNewEntityJson(json);
                    auditRepository.persist(audit);

                    // Атомарно с persist: кладём в Outbox
                    auditOutboxHelper.enqueue(
                            audit.getId() != null ? audit.getId().toString() : "unknown",
                            "AuditUpdated",
                            auditMapper.toDto(audit));

                    log.infof("Audit UPDATE: entityType=%s", audit.getEntityType());
                });
    }
}


