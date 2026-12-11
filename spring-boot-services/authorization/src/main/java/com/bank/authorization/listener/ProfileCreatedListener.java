package com.bank.authorization.listener;

import com.bank.authorization.dto.ProfileCreatedEvent;
import com.bank.authorization.service.ProfileActivationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Слушатель {@code profile.created} (SPEC §4.5): профиль клиента создан — активировать пользователя.
 *
 * <p>Отдельный слушатель со своей группой {@code authorization-profile-created} и своей фабрикой контейнеров
 * (значение — обычная строка JSON, разбираем сами): с регистрацией и командами {@code user.*} он по коду не связан.
 * Событие может прийти повторно (at-least-once) — активация идемпотентна, см. {@link ProfileActivationService}.
 *
 * <p>Событие, которое обработать невозможно (не JSON, нет {@code userId}/{@code profileId}), пропускается с WARN
 * без исключения: исключение только зациклило бы повторы. Ошибка БД, наоборот, выбрасывается наружу —
 * сообщение будет обработано повторно. Содержимое сообщения в лог не пишется.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ProfileCreatedListener {

    private final ObjectMapper objectMapper;
    private final ProfileActivationService activationService;

    @KafkaListener(
            topics = "${topics.profile_created}",
            groupId = "authorization-profile-created",
            containerFactory = "profileCreatedListenerContainerFactory")
    public void onProfileCreated(String payload) {
        if (payload == null || payload.isBlank()) {
            log.warn("profile.created with an empty payload skipped");
            return;
        }

        final ProfileCreatedEvent event;
        try {
            event = objectMapper.readValue(payload, ProfileCreatedEvent.class);
        } catch (JsonProcessingException e) {
            log.warn("profile.created with an unreadable payload skipped");
            return;
        }

        if (event == null || event.userId() == null || event.profileId() == null
                || event.userId() <= 0 || event.profileId() <= 0) {
            log.warn("profile.created without a valid userId/profileId skipped");
            return;
        }

        activationService.activate(event.userId(), event.profileId());
    }
}

