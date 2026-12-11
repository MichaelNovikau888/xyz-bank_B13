package com.bank.payment.history;

import com.bank.payment.outbox.OutboxEvent;
import com.bank.payment.outbox.OutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Публикует платёжные события в топик {@code payment.events} через Outbox.
 *
 * <p>Запись в outbox происходит в той же транзакции что и изменение {@code Payment} —
 * гарантирует at-least-once доставку в history-service без риска потери события
 * при падении между коммитом БД и отправкой в Kafka.
 *
 * <p>Топик {@code payment.events} слушает history-service (HistoryKafkaListener).
 *
 * <p>Используется двумя сервисами:
 * <ul>
 *   <li>{@link com.bank.payment.service.PaymentService} — при создании платежа</li>
 *   <li>{@link com.bank.payment.service.PaymentStatusService} — при изменении статуса</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventOutboxHelper {

    static final String TOPIC = "payment.events";

    private final OutboxRepository outboxRepository;
    private final ObjectMapper     objectMapper;

    /**
     * Ставит в outbox событие создания платежа (тип {@code PaymentCreated}).
     *
     * @param partitionKey ключ партиции — обычно {@code paymentId.toString()}
     * @param payload      объект события (будет сериализован в JSON)
     */
    public void enqueuePaymentCreated(String partitionKey, Object payload) {
        enqueue(partitionKey, "PaymentCreated", payload);
    }

    /**
     * Ставит в outbox событие изменения статуса платежа (тип {@code PaymentStatusChanged}).
     *
     * @param partitionKey ключ партиции — обычно {@code paymentId.toString()}
     * @param payload      объект события (будет сериализован в JSON)
     */
    public void enqueuePaymentStatusChanged(String partitionKey, Object payload) {
        enqueue(partitionKey, "PaymentStatusChanged", payload);
    }

    // ── private ───────────────────────────────────────────────────────────────

    private void enqueue(String partitionKey, String eventType, Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(
                    "Failed to serialize payment event type=" + eventType, e);
        }
        outboxRepository.save(OutboxEvent.builder()
                .topic(TOPIC)
                .partitionKey(partitionKey)
                .eventType(eventType)
                .payload(json)
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build());
        log.debug("PaymentEventOutbox enqueued: type={} key={} topic={}", eventType, partitionKey, TOPIC);
    }
}


