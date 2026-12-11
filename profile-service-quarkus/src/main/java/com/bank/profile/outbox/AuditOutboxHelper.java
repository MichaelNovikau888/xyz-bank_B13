package com.bank.profile.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.LocalDateTime;

/**
 * Ставит аудит-события в Outbox для топика, указанного в конфигурации.
 *
 * <p>Вызывается из {@link com.bank.profile.service.impl.AuditServiceImpl} внутри
 * уже открытой транзакции — атомарно с сохранением аудита в БД.
 *
 * <p>До v28: {@code AuditProducer} использовал SmallRye {@code Emitter.send()} напрямую.
 * Недостатки: потеря события при недоступности брокера, отсутствие retry.
 * Теперь {@code OutboxRelayScheduler} гарантирует at-least-once доставку.
 */
@ApplicationScoped
public class AuditOutboxHelper {

    private static final Logger log = Logger.getLogger(AuditOutboxHelper.class);
    private static final String AUDIT_TOPIC = "audit.logs";

    @Inject
    OutboxRepository outboxRepository;

    @Inject
    ObjectMapper objectMapper;

    /**
     * Ставит аудит-событие в Outbox.
     *
     * @param partitionKey идентификатор сущности
     * @param eventType    тип события: AuditCreated / AuditUpdated
     * @param payload      объект для сериализации (AuditDto)
     */
    public void enqueue(String partitionKey, String eventType, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(
                    "Failed to serialize audit payload for eventType=" + eventType, e);
        }
        OutboxEvent event = OutboxEvent.builder()
                .topic(AUDIT_TOPIC)
                .partitionKey(partitionKey)
                .eventType(eventType)
                .payload(json)
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build();
        outboxRepository.persist(event);
        log.debugf("AuditOutbox enqueued: type=%s key=%s", eventType, partitionKey);
    }
}


