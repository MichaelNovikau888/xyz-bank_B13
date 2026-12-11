package com.bank.payment.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Ставит аудит-события в Outbox для топика {@code audit.logs}.
 *
 * <p>Вызывается из {@link com.bank.payment.service.PaymentService} внутри
 * уже открытой {@code @Transactional} транзакции — атомарно с сохранением платежа.
 * {@code OutboxRelayScheduler} публикует событие когда брокер доступен.
 *
 * <p>До v28 payment-api не имел аудита совсем. Теперь каждый успешно созданный платёж
 * порождает аудит-запись через {@code AuditEvent}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditOutboxHelper {

    private static final String AUDIT_TOPIC = "audit.logs";

    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    /**
     * Ставит аудит-событие платежа в Outbox.
     *
     * @param partitionKey идентификатор платежа (payment_id)
     * @param eventType    тип события: PaymentAuditCreated
     * @param payload      объект для сериализации (AuditEvent)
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


