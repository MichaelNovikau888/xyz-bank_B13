package com.bank.authorization.service;

import com.bank.authorization.dto.CreateStaffRequest;
import com.bank.authorization.dto.StaffAuditSnapshot;
import com.bank.authorization.dto.StaffUserPage;
import com.bank.authorization.dto.StaffUserResponse;
import com.bank.authorization.entity.OperationType;
import com.bank.authorization.entity.User;
import com.bank.authorization.exception.AuthApiException;
import com.bank.authorization.mapper.UserMapper;
import com.bank.authorization.outbox.AuthOutboxHelper;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.security.CustomUserDetailsService;
import com.bank.authorization.service.UserRegistrationService.UserStatus;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/**
 * Администрирование учётных записей: создание сотрудников, смена роли и статуса, список (B5).
 * Доступ ограничивает контроллер ({@code hasRole('ADMIN')}); здесь — правила предметной области.
 *
 * <p>Правила (design B5, решения 3–6, 12):
 * <ul>
 *   <li>создаются только {@code OPERATOR} и {@code ADMIN}: {@code status=ACTIVE}, {@code profileId=null};</li>
 *   <li>роль меняется только у сотрудников ({@code OPERATOR} ↔ {@code ADMIN}); клиента «повысить» нельзя;</li>
 *   <li>статус — {@code ACTIVE} или {@code BLOCKED}, у любой учётной записи;</li>
 *   <li>роль и статус <b>себе</b> менять нельзя (сравнение по {@code users.id} = {@code sub} токена);</li>
 *   <li>нельзя оставить систему без активного администратора: ни сменой роли, ни блокировкой последнего
 *       {@code ACTIVE}-{@code ADMIN} (заблокированный администратор сохраняет токен до {@code exp}, поэтому
 *       считаются только активные);</li>
 *   <li>проверки идут в одной транзакции с изменением, строки активных администраторов заблокированы
 *       ({@link UserRepository#lockAllByRoleAndStatus}), поэтому гонка «два ADMIN лишают друг друга роли»
 *       невозможна;</li>
 *   <li>каждое действие — запись в аудит с актором из токена и событие в outbox ({@code auth.user.events});
 *       хэш пароля нигде не выводится.</li>
 * </ul>
 * Ошибки — {@link AuthApiException} (400 / 404 / 409), тексты фиксированные: email и значения из запроса в них
 * не попадают.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminUserService {

    static final int MAX_PAGE_SIZE = 100;
    private static final String EVENTS_TOPIC = "auth.user.events";
    private static final String UNIQUE_VIOLATION_SQLSTATE = "23505";
    private static final int MAX_CAUSE_DEPTH = 10;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthOutboxHelper outboxHelper;
    private final AuditService auditService;
    private final UserMapper userMapper;

    /** Создаёт сотрудника. Пароль кодируется тем же {@code PasswordEncoder}, что и при регистрации. */
    @Transactional
    public StaffUserResponse createStaff(CreateStaffRequest request, BankPrincipal actor) {
        final Role role = parseStaffRole(request.role());
        final String email = CustomUserDetailsService.normalizeEmail(request.email());
        if (userRepository.existsByEmail(email)) {
            throw AuthApiException.conflict("Email is already registered");
        }

        final User user = new User();
        user.setEmail(email);
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setFullName(request.fullName());
        user.setPhoneNumber(request.phoneNumber());
        user.setRole(role.authority());
        user.setStatus(UserStatus.ACTIVE.name());
        user.setProfileId(null);

        final User saved;
        try {
            saved = userRepository.save(user);
        } catch (DataIntegrityViolationException e) {
            // Два параллельных запроса оба прошли existsByEmail. В 409 превращаем только нарушение
            // уникальности email; любое другое нарушение — настоящая ошибка и остаётся 500 (находка №78).
            if (isEmailUniqueViolation(e)) {
                throw AuthApiException.conflict("Email is already registered");
            }
            throw e;
        }

        outboxHelper.enqueue(EVENTS_TOPIC, String.valueOf(saved.getId()), "UserCreated", userMapper.toDto(saved));
        auditService.logStaffAction(OperationType.CREATE, saved.getId(), snapshotOf(saved), actor.userId());

        log.info("Staff created: id={} role={} by={}", saved.getId(), role.name(), actor.userId());
        return toResponse(saved);
    }

    /** Список пользователей постранично: необязательные фильтры {@code role} и {@code status}, сортировка по id. */
    @Transactional(readOnly = true)
    public StaffUserPage list(String role, String status, int page, int size) {
        if (page < 0) {
            throw AuthApiException.badRequest("page must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw AuthApiException.badRequest("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        final String roleFilter = hasText(role) ? parseRole(role).authority() : null;
        final String statusFilter = hasText(status) ? parseStatus(status).name() : null;

        final Pageable pageable = PageRequest.of(page, size, Sort.by("id"));
        final Page<User> result;
        if (roleFilter != null && statusFilter != null) {
            result = userRepository.findByRoleAndStatus(roleFilter, statusFilter, pageable);
        } else if (roleFilter != null) {
            result = userRepository.findByRole(roleFilter, pageable);
        } else if (statusFilter != null) {
            result = userRepository.findByStatus(statusFilter, pageable);
        } else {
            result = userRepository.findAll(pageable);
        }
        return new StaffUserPage(result.getContent().stream().map(AdminUserService::toResponse).toList(),
                result.getTotalElements(), page, size);
    }

    /** Меняет роль сотрудника ({@code OPERATOR} ↔ {@code ADMIN}). */
    @Transactional
    public StaffUserResponse changeRole(long id, String rawRole, BankPrincipal actor) {
        final Role newRole = parseStaffRole(rawRole);
        rejectSelf(id, actor);

        final List<User> activeAdmins = lockActiveAdmins();
        final User user = load(id);

        final Role current = roleOf(user);
        if (current == null || current == Role.USER) {
            throw AuthApiException.conflict("Role can be changed for staff accounts only");
        }
        if (current == newRole) {
            return toResponse(user); // ничего не меняется — нет ни события, ни записи аудита
        }
        if (current == Role.ADMIN && isActive(user) && activeAdmins.size() <= 1) {
            throw AuthApiException.conflict("Cannot remove the role of the last active administrator");
        }

        user.setRole(newRole.authority());
        return saveChange(user, actor);
    }

    /** Меняет статус учётной записи на {@code ACTIVE} или {@code BLOCKED}. */
    @Transactional
    public StaffUserResponse changeStatus(long id, String rawStatus, BankPrincipal actor) {
        final UserStatus newStatus = parseChangeableStatus(rawStatus);
        rejectSelf(id, actor);

        final List<User> activeAdmins = lockActiveAdmins();
        final User user = load(id);

        if (newStatus.name().equals(user.getStatus())) {
            return toResponse(user);
        }
        if (newStatus == UserStatus.BLOCKED
                && roleOf(user) == Role.ADMIN && isActive(user) && activeAdmins.size() <= 1) {
            throw AuthApiException.conflict("Cannot block the last active administrator");
        }

        user.setStatus(newStatus.name());
        return saveChange(user, actor);
    }

    // ── внутренности ──────────────────────────────────────────────────────────

    private StaffUserResponse saveChange(User user, BankPrincipal actor) {
        final User saved = userRepository.save(user);
        outboxHelper.enqueue(EVENTS_TOPIC, String.valueOf(saved.getId()), "UserUpdated", userMapper.toDto(saved));
        auditService.logStaffAction(OperationType.UPDATE, saved.getId(), snapshotOf(saved), actor.userId());
        log.info("User changed by staff: id={} role={} status={} by={}",
                saved.getId(), saved.getRole(), saved.getStatus(), actor.userId());
        return toResponse(saved);
    }

    /** Блокирует строки активных администраторов до конца транзакции и возвращает их. */
    private List<User> lockActiveAdmins() {
        return userRepository.lockAllByRoleAndStatus(Role.ADMIN.authority(), UserStatus.ACTIVE.name());
    }

    private User load(long id) {
        return userRepository.findById(id).orElseThrow(() -> AuthApiException.notFound("User not found"));
    }

    private static void rejectSelf(long id, BankPrincipal actor) {
        if (String.valueOf(id).equals(actor.userId())) {
            throw AuthApiException.conflict("You cannot change your own role or status");
        }
    }

    private static boolean isActive(User user) {
        return UserStatus.ACTIVE.name().equals(user.getStatus());
    }

    /** Роль из БД; {@code null}, если там неизвестное значение. */
    private static Role roleOf(User user) {
        try {
            return Role.fromAuthority(user.getRole());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Role parseRole(String raw) {
        try {
            return Role.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw AuthApiException.badRequest("Unknown role: expected USER, OPERATOR or ADMIN");
        }
    }

    private static Role parseStaffRole(String raw) {
        final Role role;
        try {
            role = Role.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw AuthApiException.badRequest("Role must be OPERATOR or ADMIN");
        }
        if (!role.isStaff()) {
            throw AuthApiException.badRequest("Role must be OPERATOR or ADMIN");
        }
        return role;
    }

    private static UserStatus parseStatus(String raw) {
        try {
            return UserStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw AuthApiException.badRequest("Unknown status");
        }
    }

    private static UserStatus parseChangeableStatus(String raw) {
        final UserStatus status;
        try {
            status = UserStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw AuthApiException.badRequest("Status must be ACTIVE or BLOCKED");
        }
        if (status != UserStatus.ACTIVE && status != UserStatus.BLOCKED) {
            throw AuthApiException.badRequest("Status must be ACTIVE or BLOCKED");
        }
        return status;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static StaffUserResponse toResponse(User user) {
        final Role role = roleOf(user);
        return new StaffUserResponse(user.getId(), user.getEmail(), user.getFullName(), user.getPhoneNumber(),
                role == null ? "UNKNOWN" : role.name(), user.getStatus(), user.getProfileId());
    }

    private static StaffAuditSnapshot snapshotOf(User user) {
        final Role role = roleOf(user);
        return new StaffAuditSnapshot(user.getId(), role == null ? "UNKNOWN" : role.name(),
                user.getStatus(), user.getProfileId());
    }

    /** Уникальность нарушена именно по email (SQLSTATE 23505 + имя ограничения/колонка содержит «email»). */
    private static boolean isEmailUniqueViolation(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof SQLException sql && UNIQUE_VIOLATION_SQLSTATE.equals(sql.getSQLState())) {
                final String text = String.valueOf(sql.getMessage()).toLowerCase(Locale.ROOT);
                return text.contains("email");
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return false;
    }
}

