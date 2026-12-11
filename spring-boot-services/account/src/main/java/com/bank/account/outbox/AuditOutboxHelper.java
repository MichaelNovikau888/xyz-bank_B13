package com.bank.account.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Ставит аудит-события в Outbox для топика audit.logs.
 *
 * <p>Вызывается из AuditServiceImpl внутри уже открытой {@code @Transactional} транзакции.
 * Это гарантирует атомарность: запись аудита в audit и запись в outbox_events
 * либо оба применяются, либо ни одно при rollback.
 *
 * <p>До исправления: AuditConsumer слушал audit.logs, сам же и писал в audit.logs —
 * Kafka round-trip внутри одного сервиса без гарантии доставки.
 * Теперь OutboxRelayScheduler публикует событие когда брокер доступен.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditOutboxHelper {

    private static final String AUDIT_TOPIC = "audit.logs";

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    /**
     * Ставит событие создания аудита в Outbox.
     *
     * @param partitionKey идентификатор сущности (account id)
     * @param payload      объект для сериализации в JSON (AuditDto)
     */
    public void enqueueAuditCreated(String partitionKey, Object payload) {
        enqueue(partitionKey, "AuditCreated", payload);
    }

    /**
     * Ставит событие обновления аудита в Outbox.
     *
     * @param partitionKey идентификатор сущности (account id)
     * @param payload      объект для сериализации в JSON (AuditDto)
     */
    public void enqueueAuditUpdated(String partitionKey, Object payload) {
        enqueue(partitionKey, "AuditUpdated", payload);
    }

    private void enqueue(String partitionKey, String eventType, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(
                    "Failed to serialize audit payload for eventType=" + eventType, e);
        }
        outboxRepository.save(OutboxEvent.builder()
                .topic(AUDIT_TOPIC)
                .partitionKey(partitionKey)
                .eventType(eventType)
                .payload(json)
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build());
        log.debug("AuditOutbox enqueued: type={} key={}", eventType, partitionKey);
    }
}


