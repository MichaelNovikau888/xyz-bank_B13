package com.bank.authorization.service;

import com.bank.authorization.dto.CreateStaffRequest;
import com.bank.authorization.dto.StaffUserPage;
import com.bank.authorization.dto.StaffUserResponse;
import com.bank.authorization.entity.OperationType;
import com.bank.authorization.entity.User;
import com.bank.authorization.exception.AuthApiException;
import com.bank.authorization.mapper.UserMapperImpl;
import com.bank.authorization.outbox.AuthOutboxHelper;
import com.bank.authorization.repository.UserRepository;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Правила предметной области администрирования персонала (B5): без БД, репозиторий — заглушка. */
@ExtendWith(MockitoExtension.class)
@DisplayName("AdminUserService — правила (B5)")
class AdminUserServiceTest {

    private static final String ACTIVE = "ACTIVE";
    private static final String BLOCKED = "BLOCKED";

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuthOutboxHelper outboxHelper;
    @Mock
    private AuditService auditService;

    private AdminUserService service;
    private final BankPrincipal actor = new BankPrincipal("1000", null, Set.of(Role.ADMIN));

    @BeforeEach
    void setUp() {
        service = new AdminUserService(userRepository, passwordEncoder, outboxHelper, auditService, new UserMapperImpl());
    }

    // ── создание ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Создание ADMIN: email в нижнем регистре, BCrypt, ACTIVE, profileId = null, событие и аудит с актором")
    void createStaff_admin_setsFixedFields() {
        when(userRepository.existsByEmail("boss@example.test")).thenReturn(false);
        when(passwordEncoder.encode("Strong-pass-1@")).thenReturn("$2a$10$encoded");
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(50L);
            return saved;
        });

        StaffUserResponse response = service.createStaff(
                new CreateStaffRequest("BOSS@Example.test", "Strong-pass-1@", "Boss Boss", null, "admin"), actor);

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("boss@example.test");
        assertThat(saved.getValue().getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(saved.getValue().getStatus()).isEqualTo(ACTIVE);
        assertThat(saved.getValue().getProfileId()).isNull();
        assertThat(saved.getValue().getPassword()).isEqualTo("$2a$10$encoded");
        assertThat(response.role()).isEqualTo("ADMIN");
        assertThat(response.status()).isEqualTo(ACTIVE);
        assertThat(response.toString()).doesNotContain("$2a$");
        verify(outboxHelper).enqueue(eq("auth.user.events"), eq("50"), eq("UserCreated"), any());
        verify(auditService).logStaffAction(eq(OperationType.CREATE), eq(50L), any(), eq("1000"));
    }

    @Test
    @DisplayName("Роль USER и неизвестная роль → 400, ничего не сохраняется")
    void createStaff_nonStaffRole_isBadRequest() {
        for (String role : new String[]{"USER", "ROLE_ADMIN", "root", " "}) {
            assertThatThrownBy(() -> service.createStaff(
                    new CreateStaffRequest("a@example.test", "Strong-pass-1@", "Name", null, role), actor))
                    .isInstanceOfSatisfying(AuthApiException.class, e -> {
                        assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(e.getCode()).isEqualTo("BAD_REQUEST");
                    });
        }
        verify(userRepository, never()).save(any());
        verifyNoInteractions(outboxHelper, auditService);
    }

    @Test
    @DisplayName("Занятый email → 409 CONFLICT, текст без email")
    void createStaff_duplicateEmail_isConflict() {
        when(userRepository.existsByEmail("dup@example.test")).thenReturn(true);

        assertThatThrownBy(() -> service.createStaff(
                new CreateStaffRequest("dup@example.test", "Strong-pass-1@", "Name", null, "OPERATOR"), actor))
                .isInstanceOfSatisfying(AuthApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getCode()).isEqualTo("CONFLICT");
                    assertThat(e.getMessage()).doesNotContain("dup@example.test");
                });
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Гонка: уникальный индекс по email → 409; другое нарушение целостности остаётся ошибкой (не 409)")
    void createStaff_uniqueViolation_onlyForEmailIsConflict() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$encoded");
        CreateStaffRequest request =
                new CreateStaffRequest("race@example.test", "Strong-pass-1@", "Name", null, "OPERATOR");

        doThrow(new DataIntegrityViolationException("x",
                new SQLException("duplicate key value violates unique constraint \"uk_users_email\"", "23505")))
                .when(userRepository).save(any(User.class));
        assertThatThrownBy(() -> service.createStaff(request, actor))
                .isInstanceOfSatisfying(AuthApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));

        doThrow(new DataIntegrityViolationException("x",
                new SQLException("null value in column \"role\" violates not-null constraint", "23502")))
                .when(userRepository).save(any(User.class));
        assertThatThrownBy(() -> service.createStaff(request, actor))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ── список ────────────────────────────────────────────────────────────────

    @Test
    @DisplayName("Список: page < 0, size вне 1..100, неизвестные role/status → 400")
    void list_invalidParameters_areBadRequest() {
        assertBadRequest(() -> service.list(null, null, -1, 20));
        assertBadRequest(() -> service.list(null, null, 0, 0));
        assertBadRequest(() -> service.list(null, null, 0, 101));
        assertBadRequest(() -> service.list("BOSS", null, 0, 20));
        assertBadRequest(() -> service.list(null, "SLEEPING", 0, 20));
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("Список: фильтры выбирают нужный запрос, формат страницы §4.3")
    void list_filtersAndPageShape() {
        User operator = user(7L, "ROLE_OPERATOR", ACTIVE);
        when(userRepository.findByRoleAndStatus(eq("ROLE_OPERATOR"), eq(ACTIVE), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(operator)));

        StaffUserPage page = service.list("operator", "active", 0, 100);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(100);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).role()).isEqualTo("OPERATOR");
        assertThat(page.toString()).doesNotContain("password");
    }

    // ── смена роли ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("OPERATOR → ADMIN: роль меняется, событие и аудит с актором")
    void changeRole_operatorToAdmin() {
        User operator = user(7L, "ROLE_OPERATOR", ACTIVE);
        givenActiveAdmins(user(8L, "ROLE_ADMIN", ACTIVE));
        when(userRepository.findById(7L)).thenReturn(Optional.of(operator));
        when(userRepository.save(operator)).thenReturn(operator);

        StaffUserResponse response = service.changeRole(7L, "ADMIN", actor);

        assertThat(operator.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(response.role()).isEqualTo("ADMIN");
        verify(outboxHelper).enqueue(eq("auth.user.events"), eq("7"), eq("UserUpdated"), any());
        verify(auditService).logStaffAction(eq(OperationType.UPDATE), eq(7L), any(), eq("1000"));
    }

    @Test
    @DisplayName("Клиента повысить нельзя (409), роль USER в запросе — 400")
    void changeRole_clientIsNotPromotable() {
        User client = user(9L, "ROLE_USER", ACTIVE);
        givenActiveAdmins(user(8L, "ROLE_ADMIN", ACTIVE));
        when(userRepository.findById(9L)).thenReturn(Optional.of(client));

        assertConflict(() -> service.changeRole(9L, "ADMIN", actor));
        assertBadRequest(() -> service.changeRole(9L, "USER", actor));
        assertThat(client.getRole()).isEqualTo("ROLE_USER");
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Свою роль и свой статус менять нельзя (сравнение по users.id = sub)")
    void changeRoleAndStatus_ofSelf_isConflict() {
        assertConflict(() -> service.changeRole(1000L, "OPERATOR", actor));
        assertConflict(() -> service.changeStatus(1000L, "BLOCKED", actor));
        verifyNoInteractions(userRepository, outboxHelper, auditService);
    }

    @Test
    @DisplayName("Последний активный ADMIN: ни снять роль, ни заблокировать (409)")
    void lastActiveAdmin_cannotLoseRoleOrBeBlocked() {
        User last = user(8L, "ROLE_ADMIN", ACTIVE);
        givenActiveAdmins(last);
        when(userRepository.findById(8L)).thenReturn(Optional.of(last));

        assertConflict(() -> service.changeRole(8L, "OPERATOR", actor));
        assertConflict(() -> service.changeStatus(8L, "BLOCKED", actor));

        assertThat(last.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(last.getStatus()).isEqualTo(ACTIVE);
        verify(userRepository, never()).save(any());
        verifyNoInteractions(outboxHelper, auditService);
    }

    @Test
    @DisplayName("Не последний ADMIN: роль снять и заблокировать можно; последовательный сценарий «остался один»")
    void admin_whenAnotherActiveAdminExists_canBeChanged_thenLastOneIsProtected() {
        User first = user(8L, "ROLE_ADMIN", ACTIVE);
        User second = user(9L, "ROLE_ADMIN", ACTIVE);
        when(userRepository.lockAllByRoleAndStatus("ROLE_ADMIN", ACTIVE))
                .thenReturn(List.of(first, second))   // первое действие: двое
                .thenReturn(List.of(second));          // второе действие: first уже не администратор
        when(userRepository.findById(8L)).thenReturn(Optional.of(first));
        when(userRepository.findById(9L)).thenReturn(Optional.of(second));
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.changeRole(8L, "OPERATOR", actor);
        assertThat(first.getRole()).isEqualTo("ROLE_OPERATOR");

        assertConflict(() -> service.changeStatus(9L, "BLOCKED", actor));
        assertThat(second.getStatus()).isEqualTo(ACTIVE);
    }

    @Test
    @DisplayName("Заблокированный администратор не считается активным: его роль снять можно, даже если он «единственный»")
    void blockedAdmin_isNotCountedAsActive() {
        User blocked = user(8L, "ROLE_ADMIN", BLOCKED);
        givenActiveAdmins(); // активных администраторов нет
        when(userRepository.findById(8L)).thenReturn(Optional.of(blocked));
        when(userRepository.save(blocked)).thenReturn(blocked);

        service.changeRole(8L, "OPERATOR", actor);

        assertThat(blocked.getRole()).isEqualTo("ROLE_OPERATOR");
    }

    @Test
    @DisplayName("Неизвестный пользователь → 404 NOT_FOUND")
    void unknownUser_isNotFound() {
        givenActiveAdmins(user(8L, "ROLE_ADMIN", ACTIVE));
        when(userRepository.findById(anyLong())).thenReturn(Optional.empty());

        for (Runnable call : List.<Runnable>of(
                () -> service.changeRole(404L, "ADMIN", actor),
                () -> service.changeStatus(404L, "BLOCKED", actor))) {
            assertThatThrownBy(call::run).isInstanceOfSatisfying(AuthApiException.class, e -> {
                assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(e.getCode()).isEqualTo("NOT_FOUND");
            });
        }
    }

    // ── смена статуса ─────────────────────────────────────────────────────────

    @Test
    @DisplayName("Статус: допустимы только ACTIVE и BLOCKED, прочее → 400")
    void changeStatus_onlyActiveOrBlocked() {
        for (String status : new String[]{"PENDING_PROFILE", "PENDING_VERIFICATION", "DELETED", " "}) {
            assertBadRequest(() -> service.changeStatus(7L, status, actor));
        }
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("BLOCKED у клиента и повторная отправка того же статуса (ничего не меняется, аудита нет)")
    void changeStatus_blocksClient_andSameStatusIsNoop() {
        User client = user(9L, "ROLE_USER", ACTIVE);
        givenActiveAdmins(user(8L, "ROLE_ADMIN", ACTIVE));
        when(userRepository.findById(9L)).thenReturn(Optional.of(client));
        when(userRepository.save(client)).thenReturn(client);

        service.changeStatus(9L, "BLOCKED", actor);
        assertThat(client.getStatus()).isEqualTo(BLOCKED);

        service.changeStatus(9L, "BLOCKED", actor);
        verify(auditService).logStaffAction(eq(OperationType.UPDATE), eq(9L), any(), eq("1000")); // ровно один раз
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private void givenActiveAdmins(User... admins) {
        when(userRepository.lockAllByRoleAndStatus("ROLE_ADMIN", ACTIVE)).thenReturn(List.of(admins));
    }

    private static User user(Long id, String role, String status) {
        User user = new User();
        user.setId(id);
        user.setEmail("u" + id + "@example.test");
        user.setRole(role);
        user.setStatus(status);
        user.setPassword("$2a$10$hashhashhashhashhashhash");
        return user;
    }

    private static void assertBadRequest(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(AuthApiException.class,
                e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    private static void assertConflict(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(AuthApiException.class, e -> {
            assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(e.getCode()).isEqualTo("CONFLICT");
        });
    }
}

