package com.bank.transfer.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Ставит аудит-события в Outbox для топика {@code audit.logs}.
 *
 * <p>Отдельный helper от {@link HistoryOutboxHelper}, потому что топики разные:
 * <ul>
 *   <li>{@code HistoryOutboxHelper} → {@code transfer.events} (history-service читает переводы)</li>
 *   <li>{@code AuditOutboxHelper}   → {@code audit.logs}      (централизованный аудит-лог)</li>
 * </ul>
 *
 * <p>Вызывается из {@link com.bank.transfer.service.AuditServiceImpl} внутри
 * уже открытой {@code @Transactional} транзакции — атомарно с сохранением аудита.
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
     * @param partitionKey идентификатор аудит-записи
     * @param eventType    тип события: AccountTransferAudited / CardTransferAudited / PhoneTransferAudited
     * @param payload      объект для сериализации (AuditDto)
     */
    public void enqueueAuditEvent(String partitionKey, String eventType, Object payload) {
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


