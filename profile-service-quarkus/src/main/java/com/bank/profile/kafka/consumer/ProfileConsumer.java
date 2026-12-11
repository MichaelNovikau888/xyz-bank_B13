package com.bank.profile.kafka.consumer;

import com.bank.profile.dto.ProfileDto;
import com.bank.profile.kafka.producer.ProfileProducer;
import com.bank.profile.metrics.ProfileMetrics;
import com.bank.profile.repository.ProfileRepository;
import com.bank.profile.service.ProfileService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;

/**
 * Kafka-консьюмер операций над профилями.
 *
 * <p>№135 (D19): каналы настроены на {@code StringDeserializer}, поэтому методы с параметром
 * {@link ProfileDto} получали бы ClassCastException. Теперь {@code @Incoming}-методы принимают
 * строку, разбирают JSON и вызывают прежние типизированные {@link #create}, {@link #update},
 * {@link #delete}, {@link #get} (тесты вызывают их напрямую). Тот же приём, что в
 * {@code RegistrationConsumer} (№122).
 *
 * <p>Неразбираемое сообщение пропускается с предупреждением (тело в лог не пишется): без DLQ-стратегии
 * на этих каналах исключение остановило бы канал на «ядовитом» сообщении.
 *
 * Idempotency (Quarkus at-least-once):
 *   CREATE — проверяем по snils (уникальный идентификатор физлица).
 *            Если профиль уже существует — пропускаем.
 *   UPDATE — идемпотентен по природе, но проверяем существование по id.
 *   DELETE — проверяем existsById, пропускаем если уже удалён.
 *   GET    — всегда идемпотентен, проверка не нужна.
 */
@ApplicationScoped
public class ProfileConsumer {

    private static final Logger log = Logger.getLogger(ProfileConsumer.class);

    @Inject ProfileService profileService;
    @Inject ProfileProducer profileProducer;
    @Inject ProfileRepository profileRepository;
    @Inject ProfileMetrics metrics;
    @Inject ObjectMapper objectMapper;

    // ── Входные точки Kafka (строка → DTO) ────────────────────────────────────

    @Incoming("profile-create-in")
    @Blocking
    @ActivateRequestContext
    public void onCreate(String payload) {
        ProfileDto dto = parse(payload, "profile.create");
        if (dto != null) create(dto);
    }

    @Incoming("profile-update-in")
    @Blocking
    @ActivateRequestContext
    public void onUpdate(String payload) {
        ProfileDto dto = parse(payload, "profile.update");
        if (dto != null) update(dto);
    }

    @Incoming("profile-delete-in")
    @Blocking
    @ActivateRequestContext
    public void onDelete(String payload) {
        ProfileDto dto = parse(payload, "profile.delete");
        if (dto != null) delete(dto);
    }

    @Incoming("profile-get-in")
    @Blocking
    @ActivateRequestContext
    public void onGet(String payload) {
        ProfileDto dto = parse(payload, "profile.get");
        if (dto != null) get(dto);
    }

    // ── Обработка ─────────────────────────────────────────────────────────────

    public void create(ProfileDto dto) {
        log.infof("Kafka [profile.create] received: profileId=%d", dto.getId());

        // ── Idempotency: CREATE ──────────────────────────────────────────────
        if (dto.getSnils() != null && profileRepository.findBySnils(dto.getSnils()).isPresent()) {
            log.warnf("Idempotency: profile with snils=%d already exists, skipping create", dto.getSnils());
            metrics.getProfileIdempotentSkipped().increment();
            return;
        }
        if (dto.getId() != null && profileRepository.findByIdOptional(dto.getId()).isPresent()) {
            log.warnf("Idempotency: profile id=%d already exists, skipping create", dto.getId());
            metrics.getProfileIdempotentSkipped().increment();
            return;
        }
        // ────────────────────────────────────────────────────────────────────

        profileService.create(dto);
        metrics.getProfilesCreated().increment();
        log.infof("Profile created: id=%d", dto.getId());
    }

    public void update(ProfileDto dto) {
        log.infof("Kafka [profile.update] received: profileId=%d", dto.getId());

        // ── Idempotency: UPDATE ──────────────────────────────────────────────
        if (dto.getId() == null || profileRepository.findByIdOptional(dto.getId()).isEmpty()) {
            log.warnf("Idempotency: profile id=%d not found for update, skipping", dto.getId());
            metrics.getProfileIdempotentSkipped().increment();
            return;
        }
        // ────────────────────────────────────────────────────────────────────

        profileService.update(dto.getId(), dto);
        metrics.getProfilesUpdated().increment();
    }

    public void delete(ProfileDto dto) {
        log.infof("Kafka [profile.delete] received: profileId=%d", dto.getId());

        // ── Idempotency: DELETE ──────────────────────────────────────────────
        if (dto.getId() == null || profileRepository.findByIdOptional(dto.getId()).isEmpty()) {
            log.warnf("Idempotency: profile id=%d already deleted or not found, skipping", dto.getId());
            metrics.getProfileIdempotentSkipped().increment();
            return;
        }
        // ────────────────────────────────────────────────────────────────────

        profileService.delete(dto.getId());
        metrics.getProfilesDeleted().increment();
    }

    public void get(ProfileDto dto) {
        log.infof("Kafka [profile.get] received: profileId=%d", dto.getId());
        // GET всегда идемпотентен — проверка не нужна
        profileProducer.sendGetResponse(profileService.get(dto.getId()));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private ProfileDto parse(String payload, String topic) {
        try {
            ProfileDto dto = objectMapper.readValue(payload, ProfileDto.class);
            if (dto == null) {
                log.warnf("%s: пустое сообщение, пропущено", topic);
            }
            return dto;
        } catch (Exception e) {
            // Текст исключения не пишем: Jackson вставляет в него кусок сообщения (email, СНИЛС, ИНН).
            log.warnf("%s: не удалось разобрать JSON (%s), сообщение пропущено",
                    topic, e.getClass().getSimpleName());
            return null;
        }
    }
}