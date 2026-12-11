package com.bank.account.unit.producers;

import com.bank.account.entity.CreditCard;
import com.bank.account.enums.CardStatus;
import com.bank.account.enums.CardType;
import com.bank.account.event.CardEvent;
import com.bank.account.producers.CardEventProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.kafka.core.KafkaTemplate;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * B8: {@code CardEvent.clientId} — это {@code profileId} владельца счёта карты, а не {@code accountId}
 * (notification-service читает {@code clientId} как profileId).
 */
@DisplayName("CardEventProducer — clientId события карты")
class CardEventProducerTest {

    private static final long ACCOUNT_ID    = 5L;
    private static final long OWNER_PROFILE = 77L;

    private KafkaTemplate<String, CardEvent> template;
    private CardEventProducer producer;
    private CreditCard card;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        template = mock(KafkaTemplate.class);
        producer = new CardEventProducer(template);

        card = new CreditCard();
        card.setId(9L);
        card.setCardNumber("4111111111111111");
        card.setAccountId(ACCOUNT_ID);
        card.setCardholderName("Test User");
        card.setCardType(CardType.VISA);
        card.setStatus(CardStatus.ACTIVE);
        card.setExpiryDate(LocalDate.now().plusYears(3));
    }

    @Test
    @DisplayName("Событие карты содержит profileId владельца счёта, а не accountId")
    void event_clientIdIsOwnerProfileId_notAccountId() {
        producer.sendCardCreated(card, OWNER_PROFILE);

        CardEvent event = capture("card.created");
        assertThat(event.getClientId()).isEqualTo("77");
        assertThat(event.getClientId()).isNotEqualTo(String.valueOf(ACCOUNT_ID));
        assertThat(event.getAccountId()).isEqualTo(ACCOUNT_ID);
        assertThat(event.getEventType()).isEqualTo("CREATED");
    }

    @Test
    @DisplayName("Все четыре вида событий уходят в свои топики с profileId владельца")
    void allEventTypes_carryOwnerProfileId() {
        producer.sendCardBlocked(card, OWNER_PROFILE);
        producer.sendCardUnblocked(card, OWNER_PROFILE);
        producer.sendCardLimitChanged(card, OWNER_PROFILE);

        assertThat(capture("card.blocked").getClientId()).isEqualTo("77");
        assertThat(capture("card.unblocked").getClientId()).isEqualTo("77");
        assertThat(capture("card.limit.changed").getClientId()).isEqualTo("77");
    }

    @Test
    @DisplayName("В событии только маска номера карты, полного номера нет")
    void event_hasOnlyMaskedNumber() {
        producer.sendCardBlocked(card, OWNER_PROFILE);

        CardEvent event = capture("card.blocked");
        assertThat(event.getMaskedCardNumber()).isEqualTo("4111 **** **** 1111");
        assertThat(event.toString()).doesNotContain("4111111111111111");
    }

    @Test
    @DisplayName("Владелец неизвестен (счёт карты не найден) → clientId = null, а не accountId")
    void event_unknownOwner_clientIdNull() {
        producer.sendCardUnblocked(card, null);

        assertThat(capture("card.unblocked").getClientId()).isNull();
    }

    private CardEvent capture(String topic) {
        ArgumentCaptor<CardEvent> captor = ArgumentCaptor.forClass(CardEvent.class);
        verify(template).send(eq(topic), eq("9"), captor.capture());
        return captor.getValue();
    }
}
