package com.bank.notification.consumer;

import com.bank.notification.event.CardNotificationEvent;
import com.bank.notification.metrics.NotificationMetrics;
import com.bank.notification.service.PushNotificationService;
import com.bank.notification.service.RedisDeduplicator;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;

import java.time.Duration;

/**
 * Kafka-консьюмер событий жизненного цикла банковских карт.
 *
 * <p>Слушает топики: card.created, card.blocked, card.unblocked, card.limit.changed
 * (объединены в канал {@code card-events} через параметр topics в application.properties).
 *
 * <p>Логика по eventType:
 * <ul>
 *   <li>CREATED       → push «Ваша карта **** XXXX выпущена»</li>
 *   <li>BLOCKED       → push «Карта **** XXXX заблокирована»</li>
 *   <li>UNBLOCKED     → push «Карта **** XXXX разблокирована»</li>
 *   <li>LIMIT_CHANGED → push «Изменён лимит по карте **** XXXX»</li>
 * </ul>
 *
 * <p>Idempotency: {@link RedisDeduplicator}, ключ {@code notif:card:{cardId}:{eventType}}, TTL=24ч.
 */
@ApplicationScoped
public class CardNotificationConsumer {

    private static final Logger   LOG          = Logger.getLogger(CardNotificationConsumer.class);
    private static final Duration DEDUP_TTL    = Duration.ofHours(24);
    private static final String   DEDUP_PREFIX = "notif:card:";

    @Inject PushNotificationService pushService;
    @Inject NotificationMetrics     metrics;
    @Inject ObjectMapper            objectMapper;
    @Inject RedisDeduplicator       dedup;

    @Incoming("card-events")
    @Blocking
    @ActivateRequestContext
    public void handleCardEvent(String payload) {
        CardNotificationEvent event;
        try {
            event = objectMapper.readValue(payload, CardNotificationEvent.class);
        } catch (Exception e) {
            LOG.errorf(e, "Failed to deserialize CardNotificationEvent: %s", payload);
            metrics.getEmailsFailed().increment();
            return;
        }

        if (event.cardId == null || event.eventType == null) {
            LOG.warnf("CardNotificationEvent missing required fields: %s", payload);
            return;
        }

        String key = DEDUP_PREFIX + event.cardId + ":" + event.eventType;

        if (dedup.isDuplicate(key)) {
            LOG.warnf("Idempotency: card_id=%d event=%s already processed, skipping",
                    event.cardId, event.eventType);
            metrics.getIdempotentSkipped().increment();
            return;
        }

        LOG.infof("[CARD %s] card_id=%d masked=%s client_id=%s",
                event.eventType, event.cardId, event.maskedCardNumber, event.clientId);

        try {
            processEvent(event);
            dedup.markProcessed(key, DEDUP_TTL);
            metrics.getEmailsSentStatusChanged().increment();
        } catch (Exception e) {
            LOG.errorf(e, "[CARD %s] Failed for card_id=%d", event.eventType, event.cardId);
            metrics.getEmailsFailed().increment();
            throw new RuntimeException("Card notification failed", e);
        }
    }

    private void processEvent(CardNotificationEvent event) {
        String clientId = event.clientId != null
                ? event.clientId
                : (event.accountId != null ? event.accountId.toString() : "unknown");

        switch (event.eventType) {
            case "CREATED"       -> pushService.sendCardCreatedPush(
                    clientId, event.cardId, event.maskedCardNumber);
            case "BLOCKED"       -> pushService.sendCardBlockedPush(
                    clientId, event.cardId, event.maskedCardNumber);
            case "UNBLOCKED"     -> pushService.sendCardUnblockedPush(
                    clientId, event.cardId, event.maskedCardNumber);
            case "LIMIT_CHANGED" -> pushService.sendCardLimitChangedPush(
                    clientId, event.cardId, event.maskedCardNumber,
                    event.dailyLimit, event.monthlyLimit);
            default -> LOG.warnf("Unknown card event type '%s' for card_id=%d",
                    event.eventType, event.cardId);
        }
    }
}


