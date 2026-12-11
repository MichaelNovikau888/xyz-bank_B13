package com.bank.antifraud.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Ставит аудит-события в Outbox для топика {@code audit.logs}.
 *
 * <p>Вызывается из {@link com.bank.antifraud.service.AuditServiceImpl} внутри
 * уже открытой транзакции. Гарантирует атомарность: запись аудита и запись
 * в outbox_events либо оба применяются, либо ни одно при rollback.
 *
 * <p>До v28: {@code AuditProducer.sendAuditLog()} отправлял в Kafka напрямую —
 * при недоступности брокера событие терялось безвозвратно.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditOutboxHelper {

    private static final String AUDIT_TOPIC = "audit.logs";

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    /**
     * Ставит аудит-событие в Outbox.
     *
     * @param partitionKey идентификатор сущности (например, id подозрительного перевода)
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


