package com.bank.notification.consumer;

import com.bank.notification.event.PaymentCreatedEvent;
import com.bank.notification.event.PaymentStatusChangedEvent;
import com.bank.notification.metrics.NotificationMetrics;
import com.bank.notification.service.EmailService;
import com.bank.notification.service.NotificationRecordService;
import com.bank.notification.service.PaymentNotificationFormatter;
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
 * Kafka-консьюмер платёжных событий.
 *
 * <p>Для каждого события:
 * <ol>
 *   <li>Idempotency guard через {@link RedisDeduplicator} (TTL=24ч)</li>
 *   <li>Push-уведомление (PushNotificationService → FCM)</li>
 *   <li>Email-уведомление (EmailService → Mailer)</li>
 * </ol>
 *
 * <p>Dedup-ключи: {@code notif:payment:{paymentId}:CREATED},
 * {@code notif:payment:{paymentId}:STATUS_CHANGED:{status}}.
 *
 * <p>Оба канала ({@code payment-created}, {@code payment-status-changed}) читаются как строка
 * (D19, №139 и №136): с типизированным методом и DLQ Quarkus требовал автогенерированный сериализатор,
 * которого нет в classpath, а при {@code StringDeserializer} в конфиге типизированный параметр давал бы
 * ClassCastException. JSON разбирают {@link #onPaymentCreated(String)} и
 * {@link #onPaymentStatusChanged(String)}, как {@code RegistrationConsumer} в profile (№122).
 */
@ApplicationScoped
public class NotificationConsumer {

    private static final Logger   LOG          = Logger.getLogger(NotificationConsumer.class);
    private static final Duration DEDUP_TTL    = Duration.ofHours(24);
    private static final String   DEDUP_PREFIX = "notif:payment:";

    /** Лишние поля в событии продюсера не должны отправлять сообщение в DLQ. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Inject EmailService                 emailService;
    @Inject PushNotificationService      pushService;
    @Inject PaymentNotificationFormatter formatter;
    @Inject NotificationRecordService    recordService;
    @Inject NotificationMetrics          metrics;
    @Inject RedisDeduplicator            dedup;

    // ── payment.created ───────────────────────────────────────────────────────

    @Incoming("payment-created")
    @Blocking
    @ActivateRequestContext
    public void onPaymentCreated(String payload) {
        handlePaymentCreated(parse(payload, PaymentCreatedEvent.class, "CREATED"));
    }

    public void handlePaymentCreated(PaymentCreatedEvent event) {
        String key = DEDUP_PREFIX + event.paymentId + ":CREATED";

        if (dedup.isDuplicate(key)) {
            LOG.warnf("Idempotency: payment_id=%d CREATED already sent, skipping", event.paymentId);
            metrics.getIdempotentSkipped().increment();
            return;
        }

        LOG.infof("[CREATED] payment_id=%d client_id=%s", event.paymentId, event.clientId);
        try {
            String pushBody = formatter.formatPaymentCreatedPush(
                    event, event.cardLastFour, null, null);
            pushService.sendPaymentCreatedPush(
                    event.clientId, event.paymentId, event.amount, event.currency, pushBody);

            emailService.sendPaymentNotification(
                    event.clientId, event.paymentId,
                    event.amount, event.currency, event.recipientAccount);

            dedup.markProcessed(key, DEDUP_TTL);
            metrics.getEmailsSentCreated().increment();
            LOG.infof("[CREATED] Notifications sent for payment_id=%d", event.paymentId);
        } catch (Exception e) {
            LOG.errorf(e, "[CREATED] Failed for payment_id=%d", event.paymentId);
            metrics.getEmailsFailed().increment();
            throw new RuntimeException("Notification failed", e);
        }
    }

    // ── payment.status.changed ────────────────────────────────────────────────

    @Incoming("payment-status-changed")
    @Blocking
    @ActivateRequestContext
    public void onPaymentStatusChanged(String payload) {
        handlePaymentStatusChanged(parse(payload, PaymentStatusChangedEvent.class, "STATUS_CHANGED"));
    }

    public void handlePaymentStatusChanged(PaymentStatusChangedEvent event) {
        String key = DEDUP_PREFIX + event.paymentId + ":STATUS_CHANGED:" + event.newStatus;

        if (dedup.isDuplicate(key)) {
            LOG.warnf("Idempotency: payment_id=%d status=%s already sent, skipping",
                    event.paymentId, event.newStatus);
            metrics.getIdempotentSkipped().increment();
            return;
        }

        LOG.infof("[STATUS_CHANGED] payment_id=%d %s→%s",
                event.paymentId, event.oldStatus, event.newStatus);
        try {
            String pushBody = formatter.formatPaymentStatusPush(event, null);
            pushService.sendPaymentStatusChangedPush(
                    event.clientId, event.paymentId, event.newStatus, event.reason, pushBody);

            emailService.sendPaymentStatusChanged(
                    event.clientId, event.paymentId,
                    event.amount, event.currency, event.recipientAccount,
                    event.newStatus, event.reason);

            recordService.saveIfFinal(
                    event.paymentId, event.clientId, event.newStatus,
                    event.amount, event.currency, event.recipientAccount, event.reason);

            dedup.markProcessed(key, DEDUP_TTL);
            metrics.getEmailsSentStatusChanged().increment();
            LOG.infof("[STATUS_CHANGED] Notifications sent for payment_id=%d status=%s",
                    event.paymentId, event.newStatus);
        } catch (Exception e) {
            LOG.errorf(e, "[STATUS_CHANGED] Failed for payment_id=%d", event.paymentId);
            metrics.getEmailsFailed().increment();
            throw new RuntimeException("Status notification failed", e);
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /**
     * Разбирает JSON. Неразбираемое тело → {@link IllegalArgumentException}: сообщение уходит в DLQ,
     * тело в лог не пишется (там могут быть реквизиты).
     */
    private static <T> T parse(String payload, Class<T> type, String tag) {
        try {
            T event = MAPPER.readValue(payload, type);
            if (event == null) {
                throw new IllegalArgumentException("[" + tag + "] пустое сообщение");
            }
            return event;
        } catch (JsonProcessingException e) {
            LOG.errorf("[%s] Unparseable payload (%d chars): %s",
                    tag, payload == null ? 0 : payload.length(), e.getOriginalMessage());
            throw new IllegalArgumentException("[" + tag + "] неразбираемое сообщение", e);
        }
    }
}