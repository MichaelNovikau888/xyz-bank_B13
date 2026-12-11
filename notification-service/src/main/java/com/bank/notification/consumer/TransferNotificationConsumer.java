package com.bank.notification.consumer;

import com.bank.notification.event.TransferNotificationEvent;
import com.bank.notification.metrics.NotificationMetrics;
import com.bank.notification.service.EmailService;
import com.bank.notification.service.NotificationRecordService;
import com.bank.notification.service.PushNotificationService;
import com.bank.notification.service.RedisDeduplicator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;

import java.time.Duration;

/**
 * Kafka-консьюмер уведомлений о переводах.
 *
 * <p>Слушает топик: {@code transfer.notification}
 *
 * <p>Канал читается как строка (D19, №136): в конфиге {@code StringDeserializer}, поэтому метод с
 * параметром {@link TransferNotificationEvent} получал бы ClassCastException. JSON разбирает
 * {@link #onTransferNotification(String)}, затем вызывается прежний {@link #handleTransferNotification}.
 *
 * <p>Логика по статусу:
 * <ul>
 *   <li>CREATED   → только push (не финальный статус)</li>
 *   <li>REVIEW    → только push (промежуточный, антифрод 10k–50k)</li>
 *   <li>COMPLETED → push + email + запись в БД</li>
 *   <li>BLOCKED   → push + email с причиной + запись в БД</li>
 *   <li>CANCELLED → push + email с причиной + запись в БД</li>
 * </ul>
 *
 * <p>Idempotency: {@link RedisDeduplicator}, ключ {@code notif:transfer:{id}:{status}}, TTL=6ч.
 */
@ApplicationScoped
public class TransferNotificationConsumer {

    private static final Logger   LOG          = Logger.getLogger(TransferNotificationConsumer.class);
    private static final Duration DEDUP_TTL    = Duration.ofHours(6);
    private static final String   DEDUP_PREFIX = "notif:transfer:";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Inject EmailService              emailService;
    @Inject PushNotificationService   pushService;
    @Inject NotificationRecordService recordService;
    @Inject NotificationMetrics       metrics;
    @Inject RedisDeduplicator         dedup;

    @Incoming("transfer-notification")
    @Blocking
    @ActivateRequestContext
    public void onTransferNotification(String payload) {
        TransferNotificationEvent event;
        try {
            event = MAPPER.readValue(payload, TransferNotificationEvent.class);
        } catch (JsonProcessingException e) {
            // без тела сообщения в логе: там могут быть реквизиты
            LOG.errorf("[TRANSFER] Unparseable payload (%d chars): %s",
                    payload == null ? 0 : payload.length(), e.getOriginalMessage());
            throw new IllegalArgumentException("transfer.notification: неразбираемое сообщение", e);
        }
        if (event == null || event.transferId == null || event.status == null) {
            throw new IllegalArgumentException("transfer.notification: нет transferId или status");
        }
        handleTransferNotification(event);
    }

    public void handleTransferNotification(TransferNotificationEvent event) {
        String key = DEDUP_PREFIX + event.transferId + ":" + event.status;

        if (dedup.isDuplicate(key)) {
            LOG.warnf("Idempotency: transfer_id=%d status=%s already processed, skipping",
                    event.transferId, event.status);
            metrics.getIdempotentSkipped().increment();
            return;
        }

        LOG.infof("[TRANSFER %s] transfer_id=%d client_id=%s type=%s amount=%s",
                event.status, event.transferId, event.clientId,
                event.transferType, event.amount);

        try {
            processEvent(event);
            dedup.markProcessed(key, DEDUP_TTL);
            metrics.getEmailsSentStatusChanged().increment();
        } catch (Exception e) {
            LOG.errorf(e, "[TRANSFER %s] Failed for transfer_id=%d", event.status, event.transferId);
            metrics.getEmailsFailed().increment();
            throw new RuntimeException("Transfer notification failed", e);
        }
    }

    private void processEvent(TransferNotificationEvent event) {
        switch (event.status) {
            case "CREATED" -> {
                pushService.sendTransferCreatedPush(
                        event.clientId, event.transferId,
                        event.transferType, event.amount, event.currency,
                        event.recipientDisplay);
                LOG.infof("[TRANSFER CREATED] Push sent: transfer_id=%d", event.transferId);
            }
            case "REVIEW" -> {
                pushService.sendTransferReviewPush(
                        event.clientId, event.transferId, event.amount, event.currency);
                LOG.infof("[TRANSFER REVIEW] Push sent: transfer_id=%d", event.transferId);
            }
            case "COMPLETED" -> {
                pushService.sendTransferFinalPush(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency, null);
                emailService.sendTransferFinalNotification(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency,
                        event.recipientDisplay, event.purpose, null, event.occurredAt);
                recordService.saveIfFinal(
                        event.transferId, event.clientId, event.status,
                        event.amount, event.currency, event.recipientDisplay, null);
                LOG.infof("[TRANSFER COMPLETED] Push+Email sent: transfer_id=%d", event.transferId);
            }
            case "BLOCKED" -> {
                pushService.sendTransferFinalPush(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency, event.reason);
                emailService.sendTransferFinalNotification(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency,
                        event.recipientDisplay, event.purpose, event.reason, event.occurredAt);
                recordService.saveIfFinal(
                        event.transferId, event.clientId, event.status,
                        event.amount, event.currency, event.recipientDisplay, event.reason);
                LOG.infof("[TRANSFER BLOCKED] Push+Email sent: transfer_id=%d reason=%s",
                        event.transferId, event.reason);
            }
            case "CANCELLED" -> {
                pushService.sendTransferFinalPush(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency, event.reason);
                emailService.sendTransferFinalNotification(
                        event.clientId, event.transferId, event.transferType,
                        event.status, event.amount, event.currency,
                        event.recipientDisplay, event.purpose, event.reason, event.occurredAt);
                recordService.saveIfFinal(
                        event.transferId, event.clientId, event.status,
                        event.amount, event.currency, event.recipientDisplay, event.reason);
                LOG.infof("[TRANSFER CANCELLED] Push+Email sent: transfer_id=%d", event.transferId);
            }
            default -> LOG.warnf("Unknown transfer status '%s' for transfer_id=%d",
                    event.status, event.transferId);
        }
    }
}