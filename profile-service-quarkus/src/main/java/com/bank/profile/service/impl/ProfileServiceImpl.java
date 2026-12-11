package com.bank.profile.service.impl;

import com.bank.profile.dto.AuditDto;
import com.bank.profile.dto.PagedProfileResponse;
import com.bank.profile.dto.ProfileDeletedEvent;
import com.bank.profile.dto.ProfileDto;
import com.bank.profile.entity.Profile;
import com.bank.profile.exception.EntityNotUniqueException;
import com.bank.profile.exception.ProfileAlreadyDeletedException;
import com.bank.profile.interceptor.Auditable;
import com.bank.profile.kafka.producer.AuditProducer;
import com.bank.profile.mapper.ProfileMapper;
import com.bank.profile.repository.ProfileRepository;
import com.bank.profile.service.ProfileService;
import com.bank.profile.util.audit.EntityType;
import com.bank.profile.util.audit.OperationType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityNotFoundException;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Реализация ProfileService.
 *
 * <h2>Soft Delete</h2>
 * Вместо физического удаления (DELETE FROM profile) устанавливается
 * {@code deleted_at = NOW()}, {@code deleted_by = актор}.
 * Все методы чтения (get, getAll, getPage) фильтруют удалённые записи
 * через {@code WHERE deleted_at IS NULL}.
 *
 * <h2>Пагинация</h2>
 * {@link #getAll()} сохранён для обратной совместимости (Kafka-консьюмеры).
 * Для REST используйте {@link #getPage(int, int)}.
 *
 * <h2>Аудит</h2>
 * CREATE и UPDATE перехватываются CDI-интерцептором {@code @Auditable}.
 * DELETE и RESTORE отправляют AuditDto вручную (нет возвращаемого значения
 * для интерцептора).
 */
@ApplicationScoped
public class ProfileServiceImpl implements ProfileService {

    private static final Logger LOG = Logger.getLogger(ProfileServiceImpl.class);
    private static final String SYSTEM_ACTOR = "SYSTEM";

    @Inject ProfileRepository profileRepository;
    @Inject ProfileMapper      profileMapper;
    @Inject AuditProducer      auditProducer;

    // ── CREATE ────────────────────────────────────────────────────────────────

    @Override
    @Transactional
    @Auditable
    public ProfileDto create(ProfileDto dto) {
        validateUniqueness(dto, null);
        Profile profile = profileMapper.toEntity(dto);
        profileRepository.persist(profile);
        LOG.infof("Profile created: id=%d, email=%s", profile.getId(), profile.getEmail());
        return profileMapper.toDto(profile);
    }

    @Override
    @Transactional
    public ProfileDto createEmpty() {
        Profile profile = new Profile();
        profileRepository.persist(profile);
        LOG.infof("Empty profile created: id=%d", profile.getId());
        return profileMapper.toDto(profile);
    }

    // ── READ ──────────────────────────────────────────────────────────────────

    @Override
    public ProfileDto get(Long id) {
        return profileMapper.toDto(
                profileRepository.findByIdAndNotDeleted(id)
                        .orElseThrow(() -> new EntityNotFoundException(
                                "Profile not found or deleted: id=" + id))
        );
    }

    /**
     * Возвращает все активные профили без пагинации.
     * Используется Kafka-консьюмерами. Для REST рекомендуется {@link #getPage}.
     */
    @Override
    public List<ProfileDto> getAll() {
        return profileRepository.findAllActive(0, Integer.MAX_VALUE).stream()
                .map(profileMapper::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Постраничный список активных профилей для REST API.
     *
     * @param page номер страницы (0-based)
     * @param size размер страницы (1–100)
     */
    @Override
    public PagedProfileResponse getPage(int page, int size) {
        List<ProfileDto> content = profileRepository.findAllActive(page, size).stream()
                .map(profileMapper::toDto)
                .collect(Collectors.toList());
        long total = profileRepository.countActive();
        return new PagedProfileResponse(content, total, page, size);
    }

    // ── UPDATE ────────────────────────────────────────────────────────────────

    @Override
    @Transactional
    @Auditable(operation = "UPDATE")
    public ProfileDto update(Long id, ProfileDto dto) {
        Profile existing = profileRepository.findByIdAndNotDeleted(id)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Profile not found or deleted: id=" + id));

        validateUniqueness(dto, id);

        existing.setEmail(dto.getEmail());
        existing.setPhoneNumber(dto.getPhoneNumber());
        existing.setNameOnCard(dto.getNameOnCard());
        existing.setSnils(dto.getSnils());
        existing.setInn(dto.getInn());
        profileRepository.persist(existing);
        LOG.infof("Profile updated: id=%d", id);
        return profileMapper.toDto(existing);
    }

    // ── SOFT DELETE ───────────────────────────────────────────────────────────

    /**
     * Soft delete с явным актором.
     * Помечает профиль как удалённый, отправляет аудит в Kafka.
     * Связанные данные (AccountDetails, Passport) не затрагиваются.
     *
     * @param id        ID профиля
     * @param deletedBy логин актора или "SYSTEM"
     */
    @Override
    @Transactional
    public void delete(Long id, String deletedBy) {
        Profile profile = profileRepository.findByIdAndNotDeleted(id)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Profile not found or already deleted: id=" + id));

        LocalDateTime now = LocalDateTime.now();
        profile.setDeletedAt(now);
        profile.setDeletedBy(deletedBy != null ? deletedBy : SYSTEM_ACTOR);
        profileRepository.persist(profile);

        LOG.infof("Profile soft-deleted: id=%d, deletedBy=%s, deletedAt=%s",
                id, profile.getDeletedBy(), now);

        // Аудит вручную (нет возвращаемого значения для @Auditable)
        AuditDto audit = new AuditDto();
        audit.setEntityType(EntityType.ProfileDto.toString());
        audit.setOperationType(OperationType.Delete.name());
        audit.setCreatedBy(profile.getDeletedBy());
        audit.setCreatedAt(now);
        audit.setEntityJson("{\"profileId\":" + id + ",\"deletedAt\":\"" + now + "\"}");
        auditProducer.sendAudit(audit);
    }

    /**
     * Делегирует в {@link #delete(Long, String)} с актором SYSTEM.
     * Сохранён для совместимости с интерфейсом {@link com.bank.profile.service.BasicCrudService}.
     */
    @Override
    public void delete(Long id) {
        delete(id, SYSTEM_ACTOR);
    }

    // ── RESTORE ───────────────────────────────────────────────────────────────

    /**
     * Восстановление профиля.
     * Сбрасывает {@code deleted_at} и {@code deleted_by}.
     * Бросает {@link ProfileAlreadyDeletedException} если профиль ни разу не удалялся
     * (нет смысла восстанавливать активный профиль).
     *
     * @param id ID профиля
     * @return восстановленный ProfileDto
     */
    @Override
    @Transactional
    public ProfileDto restore(Long id) {
        Profile profile = profileRepository.findByIdIncludingDeleted(id)
                .orElseThrow(() -> new EntityNotFoundException(
                        "Profile not found: id=" + id));

        if (!profile.isDeleted()) {
            throw new IllegalStateException("Profile id=" + id + " is not deleted, nothing to restore");
        }

        String restoredBy = profile.getDeletedBy();
        profile.setDeletedAt(null);
        profile.setDeletedBy(null);
        profileRepository.persist(profile);

        LOG.infof("Profile restored: id=%d (was deleted by %s)", id, restoredBy);

        LocalDateTime restoredAt = LocalDateTime.now();
        AuditDto audit = new AuditDto();
        audit.setEntityType(EntityType.ProfileDto.toString());
        audit.setOperationType("RESTORE");
        audit.setCreatedBy(SYSTEM_ACTOR);
        audit.setCreatedAt(restoredAt);
        audit.setEntityJson("{\"profileId\":" + id + ",\"restoredAt\":\"" + restoredAt + "\"}");
        auditProducer.sendAudit(audit);

        return profileMapper.toDto(profile);
    }

    // ── Private ───────────────────────────────────────────────────────────────

    /**
     * Проверяет уникальность email, inn, snils.
     * При обновлении (excludeId != null) пропускает текущую запись.
     */
    private void validateUniqueness(ProfileDto dto, Long excludeId) {
        if (dto.getEmail() != null) {
            profileRepository.findByEmail(dto.getEmail())
                    .filter(p -> !p.getId().equals(excludeId))
                    .ifPresent(p -> { throw new EntityNotUniqueException(
                            Profile.class.getSimpleName(), "email"); });
        }
        if (dto.getInn() != null) {
            profileRepository.findByInn(dto.getInn())
                    .filter(p -> !p.getId().equals(excludeId))
                    .ifPresent(p -> { throw new EntityNotUniqueException(
                            Profile.class.getSimpleName(), "inn"); });
        }
        if (dto.getSnils() != null) {
            profileRepository.findBySnils(dto.getSnils())
                    .filter(p -> !p.getId().equals(excludeId))
                    .ifPresent(p -> { throw new EntityNotUniqueException(
                            Profile.class.getSimpleName(), "snils"); });
        }
    }
}


