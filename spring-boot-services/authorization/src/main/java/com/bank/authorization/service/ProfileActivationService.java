package com.bank.authorization.service;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.UserRegistrationService.UserStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Активация клиента после создания профиля (событие {@code profile.created}).
 *
 * <p>Правило (SPEC B4, design п. 1, 8): {@code profile_id := profileId} и {@code status := ACTIVE}, если
 * пользователь в статусе {@code PENDING_PROFILE} и его {@code profile_id} пуст или уже равен присланному.
 * Обновление выполняет одна условная команда в БД, поэтому:
 * <ul>
 *   <li>повторная доставка события ничего не меняет;</li>
 *   <li>чужой профиль не перезаписывается;</li>
 *   <li>заблокированный администратором пользователь не возвращается в {@code ACTIVE};</li>
 *   <li>неизвестный {@code userId} — только WARN и результат {@link Result#UNKNOWN_USER}, без исключения
 *       (исключение зациклило бы повтор на событии, которое обработать нельзя никогда).</li>
 * </ul>
 * В логи попадают только идентификаторы и статус.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileActivationService {

    /** Чем закончилась обработка события. */
    public enum Result {
        /** Профиль записан, пользователь стал {@code ACTIVE}. */
        ACTIVATED,
        /** Уже активирован с тем же профилем (повторная доставка) — изменений нет. */
        ALREADY_ACTIVE,
        /** Пользователя с таким id нет. */
        UNKNOWN_USER,
        /** Условие не выполнено (заблокирован, другой профиль, не ждёт профиль) — изменений нет. */
        NOT_APPLICABLE
    }

    private final UserRepository userRepository;

    @Transactional
    public Result activate(long userId, long profileId) {
        final int updated = userRepository.activateProfile(
                userId, profileId, UserStatus.PENDING_PROFILE.name(), UserStatus.ACTIVE.name());
        if (updated > 0) {
            log.info("Client activated: userId={} profileId={}", userId, profileId);
            return Result.ACTIVATED;
        }

        final Optional<User> found = userRepository.findById(userId);
        if (found.isEmpty()) {
            log.warn("profile.created for an unknown user skipped: userId={}", userId);
            return Result.UNKNOWN_USER;
        }

        final User user = found.get();
        if (UserStatus.ACTIVE.name().equals(user.getStatus()) && Long.valueOf(profileId).equals(user.getProfileId())) {
            log.debug("profile.created repeated, nothing to change: userId={} profileId={}", userId, profileId);
            return Result.ALREADY_ACTIVE;
        }

        log.warn("profile.created ignored: userId={} status={} currentProfileId={} eventProfileId={}",
                userId, user.getStatus(), user.getProfileId(), profileId);
        return Result.NOT_APPLICABLE;
    }
}

