package com.bank.account.producers;

import com.bank.account.entity.CreditCard;
import com.bank.account.event.CardEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * Kafka producer for credit card lifecycle events.
 */
 /**
 * <p>Topics:
 * <ul>
 *   <li>{@code card.created} — новая карта выпущена</li>
 *   <li>{@code card.blocked} — карта заблокирована</li>
 *   <li>{@code card.unblocked} — карта разблокирована</li>
 *   <li>{@code card.limit.changed} — изменён лимит</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CardEventProducer {

    private static final String CARD_CREATED_TOPIC = "card.created";
    private static final String CARD_BLOCKED_TOPIC = "card.blocked";
    private static final String CARD_UNBLOCKED_TOPIC = "card.unblocked";
    private static final String CARD_LIMIT_CHANGED_TOPIC = "card.limit.changed";

    private final KafkaTemplate<String, CardEvent> cardEventKafkaTemplate;

    /** {@code ownerProfileId} — profileId владельца счёта карты; уходит в {@code CardEvent.clientId}. */
    public void sendCardCreated(CreditCard card, Long ownerProfileId) {
        send(CARD_CREATED_TOPIC, card, ownerProfileId, "CREATED");
    }

    public void sendCardBlocked(CreditCard card, Long ownerProfileId) {
        send(CARD_BLOCKED_TOPIC, card, ownerProfileId, "BLOCKED");
    }

    public void sendCardUnblocked(CreditCard card, Long ownerProfileId) {
        send(CARD_UNBLOCKED_TOPIC, card, ownerProfileId, "UNBLOCKED");
    }

    public void sendCardLimitChanged(CreditCard card, Long ownerProfileId) {
        send(CARD_LIMIT_CHANGED_TOPIC, card, ownerProfileId, "LIMIT_CHANGED");
    }

    private void send(String topic, CreditCard card, Long ownerProfileId, String eventType) {
        CardEvent event = toEvent(card, ownerProfileId, eventType);
        log.info("Publishing {} event for card ID: {}", eventType, card.getId());
        cardEventKafkaTemplate.send(topic, String.valueOf(card.getId()), event);
    }

    private CardEvent toEvent(CreditCard card, Long ownerProfileId, String eventType) {
        // Mask card number for the event payload (never send plain number)
        String masked = card.getCardNumber() != null && card.getCardNumber().length() == 16
                ? card.getCardNumber().substring(0, 4) + " **** **** " + card.getCardNumber().substring(12)
                : "****";

        return CardEvent.builder()
                .cardId(card.getId())
                .maskedCardNumber(masked)
                .accountId(card.getAccountId())
                // clientId = profileId владельца счёта карты (B8): так его читает notification-service.
                // null — только если счёт карты не найден (legacy-данные).
                .clientId(ownerProfileId != null ? ownerProfileId.toString() : null)
                .cardholderName(card.getCardholderName())
                .cardType(card.getCardType())
                .status(card.getStatus())
                .dailyLimit(card.getDailyLimit())
                .monthlyLimit(card.getMonthlyLimit())
                .expiryDate(card.getExpiryDate())
                .eventTime(LocalDateTime.now())
                .eventType(eventType)
                .build();
    }
}

