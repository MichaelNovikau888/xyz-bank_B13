package com.bank.notification.consumer;

import com.bank.notification.event.UserRegisteredEvent;
import com.bank.notification.metrics.NotificationMetrics;
import com.bank.notification.service.EmailService;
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
 * Kafka-консьюмер событий регистрации пользователей.
 *
 * <p>Слушает топик: {@code auth.user.registered}
 *
 * <p>Канал читается как строка (D19, №136): в конфиге {@code StringDeserializer}, а прежний метод
 * принимал {@link UserRegisteredEvent} — ClassCastException на каждом сообщении, welcome-письма не уходили.
 * Теперь JSON разбирает {@link #onMessage(String)}, затем вызывается прежний {@link #onUserRegistered}.
 *
 * <p>При получении события:
 * <ol>
 *   <li>Idempotency guard через {@link RedisDeduplicator} (TTL=24ч)</li>
 *   <li>Welcome email с приветствием</li>
 *   <li>Push-уведомление «Добро пожаловать» (best-effort — токена может ещё не быть)</li>
 * </ol>
 *
 * <p>Неразбираемое сообщение → {@link IllegalArgumentException}, сообщение уходит в DLQ.
 * Ошибка отправки письма/push только логируется и в DLQ не попадает (поведение прежнее; тест
 * {@code onUserRegistered_emailFails_pushNotCalled} это закрепляет).
 */
@ApplicationScoped
public class RegistrationNotificationConsumer {

    private static final Logger   LOG          = Logger.getLogger(RegistrationNotificationConsumer.class);
    private static final Duration DEDUP_TTL    = Duration.ofHours(24);
    private static final String   DEDUP_PREFIX = "notif:registration:";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Inject EmailService            emailService;
    @Inject PushNotificationService pushService;
    @Inject NotificationMetrics     metrics;
    @Inject RedisDeduplicator       dedup;

    @Incoming("auth-user-registered")
    @Blocking
    @ActivateRequestContext
    public void onMessage(String payload) {
        UserRegisteredEvent event;
        try {
            event = MAPPER.readValue(payload, UserRegisteredEvent.class);
        } catch (JsonProcessingException e) {
            // без тела сообщения в логе: там email и телефон клиента
            LOG.errorf("[REGISTRATION] Unparseable payload (%d chars): %s",
                    payload == null ? 0 : payload.length(), e.getOriginalMessage());
            throw new IllegalArgumentException("auth.user.registered: неразбираемое сообщение", e);
        }
        if (event == null || event.getUserId() == null) {
            throw new IllegalArgumentException("auth.user.registered: нет userId");
        }
        onUserRegistered(event);
    }

    public void onUserRegistered(UserRegisteredEvent event) {
        String key = DEDUP_PREFIX + event.getUserId();

        if (dedup.isDuplicate(key)) {
            LOG.warnf("Idempotency: registration userId=%d already processed, skipping",
                    event.getUserId());
            metrics.getIdempotentSkipped().increment();
            return;
        }

        LOG.infof("[REGISTRATION] userId=%d", event.getUserId());

        try {
            emailService.sendWelcomeEmail(
                    event.getEmail(), event.getFullName(), event.getUserId());

            pushService.sendWelcomePush(
                    String.valueOf(event.getUserId()), event.getFullName());

            dedup.markProcessed(key, DEDUP_TTL);
            metrics.getNotificationSent().increment();
            LOG.infof("[REGISTRATION] Notifications sent for userId=%d", event.getUserId());
        } catch (Exception e) {
            LOG.errorf(e, "[REGISTRATION] Failed to send notifications for userId=%d",
                    event.getUserId());
            // Не пробрасываем (прежнее поведение): сообщение в DLQ не попадёт
        }
    }
}