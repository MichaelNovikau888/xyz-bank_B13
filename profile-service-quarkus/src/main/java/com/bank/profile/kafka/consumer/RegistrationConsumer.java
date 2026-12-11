package com.bank.profile.kafka.consumer;

import com.bank.profile.dto.ProfileCreatedEvent;
import com.bank.profile.dto.UserRegisteredEvent;
import com.bank.profile.entity.Profile;
import com.bank.profile.outbox.OutboxEvent;
import com.bank.profile.outbox.OutboxRepository;
import com.bank.profile.repository.ProfileRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.hibernate.exception.ConstraintViolationException;
import org.jboss.logging.Logger;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Потребитель {@code auth.user.registered} (SPEC §4.5, B10): создаёт профиль клиента из данных
 * регистрации и отвечает событием {@code profile.created} (через outbox —
 * {@code com.bank.profile.outbox.OutboxRelayScheduler} публикует его так же, как и аудит-события).
 *
 * <p>Роль/владение здесь не проверяются (design, решение 1): у Kafka-команд нет токена, права на
 * доступ к данным клиента проверяет только {@code ProfileResource} (HTTP-граница).
 *
 * <h2>Идемпотентность и гонки (at-least-once, design п. 4–5)</h2>
 * <ul>
 *   <li>Уникальность {@code profile.user_id} — источник истины. Перед вставкой профиль ищется по
 *       {@code userId}: если уже есть — событие не создаёт дубль, но {@code profile.created}
 *       публикуется заново (повторная доставка не должна терять ответ, если он был потерян).</li>
 *   <li>Гонка двух одинаковых событий: обе проверки могут пройти параллельно — тогда один из
 *       потоков упрётся в уникальный индекс при вставке ({@link ConstraintViolationException}).
 *       Это не ошибка: перечитываем профиль по {@code userId} и публикуем {@code profile.created}
 *       с его id, как и в штатном повторе (образец — {@code HistoryKafkaListener.saveEventIdempotent}).</li>
 * </ul>
 *
 * <h2>Транзакции</h2>
 * Запись профиля и запись в outbox идут в одной транзакции ({@link #createProfileAndEnqueue}):
 * либо обе, либо ни одной. Публикация {@code profile.created} в идемпотентном/гоночном случае — в
 * отдельной новой транзакции ({@link #enqueueProfileCreated}, ничего больше не меняет).
 * {@code QuarkusTransaction.requiringNew()}, а не {@code @Transactional}: вызовы идут из одного и
 * того же CDI-бина (без него сработал бы только один из двух методов — самовызов обходит
 * CDI-перехватчик {@code @Transactional}).
 */
@ApplicationScoped
public class RegistrationConsumer {

    private static final Logger log = Logger.getLogger(RegistrationConsumer.class);

    private static final String PROFILE_CREATED_TOPIC = "profile.created";
    private static final String PROFILE_CREATED_EVENT_TYPE = "ProfileCreated";

    @Inject ProfileRepository profileRepository;
    @Inject OutboxRepository outboxRepository;
    @Inject ObjectMapper objectMapper;

    @Incoming("auth-user-registered-in")
    @Blocking
    @ActivateRequestContext
    public void onMessage(String payload) {
        UserRegisteredEvent event;
        try {
            event = objectMapper.readValue(payload, UserRegisteredEvent.class);
        } catch (Exception e) {
            // Текст исключения не пишем: Jackson вставляет в него кусок сообщения (email клиента).
            log.warnf("auth.user.registered: не удалось разобрать JSON (%s), сообщение пропущено",
                    e.getClass().getSimpleName());
            return;
        }
        onUserRegistered(event);
    }

    public void onUserRegistered(UserRegisteredEvent event) {
        if (event == null || event.getUserId() == null || event.getUserId() <= 0) {
            log.warn("auth.user.registered без валидного userId пропущено");
            return;
        }
        Long userId = event.getUserId();

        Optional<Profile> existing = profileRepository.findByUserId(userId);
        if (existing.isPresent()) {
            log.infof("auth.user.registered: профиль userId=%d уже существует (id=%d) — "
                            + "повторная доставка, publish profile.created ещё раз",
                    userId, existing.get().getId());
            enqueueProfileCreated(userId, existing.get().getId());
            return;
        }

        try {
            Long profileId = createProfileAndEnqueue(event);
            log.infof("Профиль создан из регистрации: userId=%d profileId=%d", userId, profileId);
        } catch (ConstraintViolationException e) {
            // Гонка двух одинаковых событий: второй поток упёрся в уникальный user_id — профиль уже есть.
            Profile raced = profileRepository.findByUserId(userId).orElseThrow(() -> e);
            log.infof("auth.user.registered: гонка по userId=%d, профиль id=%d уже создан другим потоком",
                    userId, raced.getId());
            enqueueProfileCreated(userId, raced.getId());
        }
    }

    /**
     * Создаёт профиль и кладёт {@code profile.created} в outbox в одной транзакции (design, решение 6).
     * Поля профиля, которых нет в событии, остаются {@code null} (design, решение 7) — их заполнит
     * позже сам клиент или ADMIN.
     *
     * <p>{@code fullName} из события кладётся в {@code nameOnCard}: другого подходящего поля в
     * {@link Profile} нет (вопрос владельцу из design.md — «Что проверить до начала»; это решение
     * по умолчанию, см. «Итог» блока).
     */
    private Long createProfileAndEnqueue(UserRegisteredEvent event) {
        return QuarkusTransaction.requiringNew().call(() -> {
            Profile profile = new Profile();
            profile.setUserId(event.getUserId());
            profile.setEmail(event.getEmail());
            profile.setNameOnCard(event.getFullName());
            profile.setPhoneNumber(event.getPhoneNumber());
            profileRepository.persist(profile);
            // GenerationType.IDENTITY: persist() уже выполнил INSERT — нарушение уникального
            // user_id (гонка) всплывает здесь же, внутри этой транзакции.
            writeOutboxEvent(event.getUserId(), profile.getId());
            return profile.getId();
        });
    }

    /** Публикует {@code profile.created} в своей собственной новой транзакции. */
    private void enqueueProfileCreated(Long userId, Long profileId) {
        QuarkusTransaction.requiringNew().run(() -> writeOutboxEvent(userId, profileId));
    }

    private void writeOutboxEvent(Long userId, Long profileId) {
        ProfileCreatedEvent event = new ProfileCreatedEvent(userId, profileId, LocalDateTime.now());
        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize ProfileCreatedEvent", e);
        }
        outboxRepository.persist(OutboxEvent.builder()
                .topic(PROFILE_CREATED_TOPIC)
                .partitionKey(String.valueOf(userId))
                .eventType(PROFILE_CREATED_EVENT_TYPE)
                .payload(payload)
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build());
    }
}