package com.bank.authorization.service;

import com.bank.authorization.dto.UserRegistrationRequest;
import com.bank.authorization.entity.Role;
import com.bank.authorization.entity.User;
import com.bank.authorization.event.UserRegisteredEvent;
import com.bank.authorization.outbox.AuthOutboxHelper;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.security.CustomUserDetailsService;
import jakarta.persistence.EntityExistsException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Сервис самостоятельной регистрации клиента (self-service registration).
 *
 * <p>Контракт метода {@link #registerUser}:
 * <ol>
 *   <li>Приводит email к единому виду ({@code trim} + lower-case) и проверяет, что он свободен.</li>
 *   <li>Создаёт {@link User} с ролью {@code ROLE_USER} (всегда: роль в запросе не учитывается),
 *       статусом {@code PENDING_PROFILE} и {@code profile_id = null}.</li>
 *   <li>В той же транзакции кладёт событие {@code UserRegistered} в outbox → топик
 *       {@code auth.user.registered} (SPEC §4.5).</li>
 * </ol>
 *
 * <p>Профиль клиента создаёт profile-service по событию {@code auth.user.registered}; когда он ответит
 * событием {@code profile.created}, {@code ProfileCreatedListener} запишет {@code profile_id} и переведёт
 * пользователя в {@code ACTIVE}. До этого вход закрыт (409 {@code PROFILE_PENDING}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserRegistrationService {

    private final UserRepository  userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthOutboxHelper outboxHelper;

    /**
     * Регистрирует нового клиента.
     *
     * @param request данные регистрации
     * @return созданный {@link User}
     * @throws EntityExistsException если email уже зарегистрирован (в том числе при гонке двух запросов:
     *                               нарушение уникального индекса тоже приводит к этому исключению)
     */
    @Transactional
    public User registerUser(UserRegistrationRequest request) {
        // 1. Email в едином виде: вход ищет пользователя по email в нижнем регистре
        final String email = CustomUserDetailsService.normalizeEmail(request.getEmail());
        if (userRepository.existsByEmail(email)) {
            throw new EntityExistsException("Email already registered: " + email);
        }

        // 2. Создаём пользователя: клиент всегда ROLE_USER, профиля ещё нет
        User user = new User();
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(request.getPassword()));
        user.setFullName(request.getFullName());
        user.setPhoneNumber(request.getPhoneNumber());
        user.setRole(Role.ROLE_USER.getValue());
        user.setStatus(UserStatus.PENDING_PROFILE.name());
        user.setProfileId(null);

        final User saved;
        try {
            saved = userRepository.save(user);
        } catch (DataIntegrityViolationException e) {
            // Два параллельных запроса оба прошли existsByEmail: второй упёрся в уникальный индекс
            log.warn("Registration rejected by a unique constraint: {}",
                    e.getMostSpecificCause().getClass().getSimpleName());
            throw new EntityExistsException("Email already registered: " + email, e);
        }

        // 3. Публикуем событие через outbox (в той же транзакции — at-least-once)
        UserRegisteredEvent event = UserRegisteredEvent.builder()
                .userId(saved.getId())
                .email(saved.getEmail())
                .fullName(saved.getFullName())
                .phoneNumber(saved.getPhoneNumber())
                .registeredAt(LocalDateTime.now())
                .build();

        outboxHelper.enqueue(
                "auth.user.registered",
                String.valueOf(saved.getId()),
                "UserRegistered",
                event
        );

        log.info("User registered: id={}", saved.getId());
        return saved;
    }

    /**
     * Статусы жизненного цикла пользователя: {@code PENDING_PROFILE → ACTIVE → BLOCKED}.
     * Вынесены во вложенный enum чтобы не создавать отдельный файл.
     */
    public enum UserStatus {
        /**
         * Устаревший статус (подтверждение email не делается, Q7). Регистрация его больше не ставит;
         * значение оставлено, чтобы старые строки в БД по-прежнему читались как «профиль не готов».
         */
        PENDING_VERIFICATION,
        /** Учётная запись есть, профиль клиента ещё не создан: вход закрыт (409 PROFILE_PENDING). */
        PENDING_PROFILE,
        ACTIVE,
        BLOCKED
    }
}

