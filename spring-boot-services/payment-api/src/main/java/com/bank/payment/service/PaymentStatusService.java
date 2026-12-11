package com.bank.payment.service;

import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.event.PaymentStatusChangedEvent;
import com.bank.payment.exception.PaymentNotFoundException;
import com.bank.payment.history.PaymentEventOutboxHelper;
import com.bank.payment.repository.PaymentRepository;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Сервис для обновления статуса платежа.
 * Используется операционистами для проверки подозрительных платежей.
 */
@Service
public class PaymentStatusService {

    private final PaymentRepository        paymentRepository;
    private final KafkaTemplate<String, PaymentStatusChangedEvent> kafkaTemplate;
    private final PaymentEventOutboxHelper paymentEventOutboxHelper;

    public PaymentStatusService(PaymentRepository paymentRepository,
                                KafkaTemplate<String, PaymentStatusChangedEvent> kafkaTemplate,
                                PaymentEventOutboxHelper paymentEventOutboxHelper) {
        this.paymentRepository        = paymentRepository;
        this.kafkaTemplate            = kafkaTemplate;
        this.paymentEventOutboxHelper = paymentEventOutboxHelper;
    }

    /**
     * Обновление статуса платежа (например, операционистом).
     *
     * <p>Публикует событие в два топика:
     * <ul>
     *   <li>{@code payment.status.changed} — для notification-service
     *       (прямой KafkaTemplate; допустимо, retry на стороне consumer)</li>
     *   <li>{@code payment.events} — для history-service
     *       (через Outbox — атомарно с обновлением Payment в БД)</li>
     * </ul>
     */
    @Transactional
    public void updatePaymentStatus(Long paymentId, PaymentStatus newStatus, String reason) {
        Payment payment = paymentRepository.findById(paymentId)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));

        PaymentStatus oldStatus = payment.getStatus();

        payment.setStatus(newStatus);
        payment.setUpdatedAt(LocalDateTime.now());
        paymentRepository.save(payment);

        PaymentStatusChangedEvent event = new PaymentStatusChangedEvent(
                payment.getId(),
                payment.getClientId(),
                oldStatus.name(),
                newStatus.name(),
                reason,
                LocalDateTime.now()
        );

        // notification-service: прямой KafkaTemplate (non-critical, допустимо)
        kafkaTemplate.send("payment.status.changed", payment.getId().toString(), event);

        // history-service: через Outbox — атомарно с обновлением Payment в БД
        paymentEventOutboxHelper.enqueuePaymentStatusChanged(
                payment.getId().toString(), event);
    }
}


