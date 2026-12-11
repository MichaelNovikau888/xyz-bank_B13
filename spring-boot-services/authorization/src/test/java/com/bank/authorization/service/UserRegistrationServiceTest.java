package com.bank.authorization.service;

import com.bank.authorization.dto.UserRegistrationRequest;
import com.bank.authorization.entity.User;
import com.bank.authorization.event.UserRegisteredEvent;
import com.bank.authorization.outbox.AuthOutboxHelper;
import com.bank.authorization.repository.UserRepository;
import jakarta.persistence.EntityExistsException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты UserRegistrationService (B4).
 *
 * <p>Покрывает:
 * <ol>
 *   <li>Успешная регистрация → User сохранён, outbox enqueued</li>
 *   <li>Email уже существует → EntityExistsException, User не сохранён</li>
 *   <li>Пароль хешируется перед сохранением</li>
 *   <li>Поля User: role=ROLE_USER, status=PENDING_PROFILE, profile_id=null</li>
 *   <li>Outbox получает верные аргументы: topic, eventType, userId</li>
 *   <li>Email сохраняется в едином виде (trim + lower-case)</li>
 *   <li>Гонка по email: нарушение уникального индекса → EntityExistsException, событие не пишется</li>
 *   <li>Событие {@code auth.user.registered} не содержит пароля</li>
 * </ol>
 *
 * <p>Раньше тесты 4 закрепляли {@code PENDING_VERIFICATION} (и неявно {@code profile_id = 0});
 * переписаны под новое поведение регистрации.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("UserRegistrationService — unit tests")
class UserRegistrationServiceTest {

    @Mock private UserRepository  userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AuthOutboxHelper outboxHelper;

    @InjectMocks
    private UserRegistrationService registrationService;

    private UserRegistrationRequest validRequest;

    @BeforeEach
    void setUp() {
        validRequest = new UserRegistrationRequest(
                "ivan@example.com",
                "Password1@",
                "Иван Иванов",
                "+79161234567"
        );
    }

    private User saved(long id) {
        User saved = new User();
        saved.setId(id);
        saved.setEmail("ivan@example.com");
        saved.setFullName("Иван Иванов");
        saved.setPhoneNumber("+79161234567");
        saved.setRole("ROLE_USER");
        saved.setStatus("PENDING_PROFILE");
        return saved;
    }

    // ── 1. Успешная регистрация ───────────────────────────────────────────────

    @Test
    @DisplayName("1. Валидный запрос → User сохранён, outbox enqueued")
    void registerUser_validRequest_savesUserAndEnqueuesOutbox() {
        when(userRepository.existsByEmail("ivan@example.com")).thenReturn(false);
        when(passwordEncoder.encode("Password1@")).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(42L));

        User result = registrationService.registerUser(validRequest);

        assertThat(result.getId()).isEqualTo(42L);
        assertThat(result.getEmail()).isEqualTo("ivan@example.com");

        verify(outboxHelper).enqueue(
                eq("auth.user.registered"),
                eq("42"),
                eq("UserRegistered"),
                any()
        );
    }

    // ── 2. Email уже существует ───────────────────────────────────────────────

    @Test
    @DisplayName("2. Email уже зарегистрирован → EntityExistsException, репозиторий не вызывается")
    void registerUser_duplicateEmail_throwsEntityExistsException() {
        when(userRepository.existsByEmail("ivan@example.com")).thenReturn(true);

        assertThatThrownBy(() -> registrationService.registerUser(validRequest))
                .isInstanceOf(EntityExistsException.class)
                .hasMessageContaining("ivan@example.com");

        verify(userRepository, never()).save(any());
        verify(outboxHelper, never()).enqueue(anyString(), anyString(), anyString(), any());
    }

    // ── 3. Пароль хешируется ─────────────────────────────────────────────────

    @Test
    @DisplayName("3. Пароль хешируется через PasswordEncoder перед сохранением")
    void registerUser_validRequest_passwordIsEncoded() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode("Password1@")).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(1L));

        registrationService.registerUser(validRequest);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());

        assertThat(captor.getValue().getPassword()).isEqualTo("$2a$hashed");
    }

    // ── 4. Поля User заполнены корректно ─────────────────────────────────────

    @Test
    @DisplayName("4. User создаётся с role=ROLE_USER, status=PENDING_PROFILE и profile_id=null (не 0)")
    void registerUser_validRequest_userHasCorrectRoleStatusAndNoProfile() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(1L));

        registrationService.registerUser(validRequest);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());

        User toBeSaved = captor.getValue();
        assertThat(toBeSaved.getRole()).isEqualTo("ROLE_USER");
        assertThat(toBeSaved.getStatus()).isEqualTo("PENDING_PROFILE");
        assertThat(toBeSaved.getProfileId()).isNull();
        assertThat(toBeSaved.getEmail()).isEqualTo("ivan@example.com");
        assertThat(toBeSaved.getFullName()).isEqualTo("Иван Иванов");
        assertThat(toBeSaved.getPhoneNumber()).isEqualTo("+79161234567");
    }

    // ── 5. Outbox payload содержит userId из сохранённой entity ──────────────

    @Test
    @DisplayName("5. Outbox partitionKey = ID сохранённого User")
    void registerUser_validRequest_outboxPartitionKeyIsUserId() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(99L));

        registrationService.registerUser(validRequest);

        verify(outboxHelper).enqueue(
                eq("auth.user.registered"),
                eq("99"),           // partitionKey = userId.toString()
                eq("UserRegistered"),
                any()
        );
    }

    // ── 6. Email приводится к единому виду ───────────────────────────────────

    @Test
    @DisplayName("6. Email сохраняется в нижнем регистре без пробелов — вход ищет пользователя по нему (B3)")
    void registerUser_mixedCaseEmail_isStoredLowerCase() {
        UserRegistrationRequest request = new UserRegistrationRequest(
                "  Ivan@Example.COM ", "Password1@", "Иван Иванов", "+79161234567");
        when(userRepository.existsByEmail("ivan@example.com")).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(1L));

        registrationService.registerUser(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getEmail()).isEqualTo("ivan@example.com");
    }

    // ── 7. Гонка по email ────────────────────────────────────────────────────

    @Test
    @DisplayName("7. Гонка по email: нарушение уникального индекса → EntityExistsException, outbox не пишется")
    void registerUser_uniqueIndexViolation_throwsEntityExistsException() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint"));

        assertThatThrownBy(() -> registrationService.registerUser(validRequest))
                .isInstanceOf(EntityExistsException.class)
                .hasMessageContaining("ivan@example.com")
                .hasCauseInstanceOf(DataIntegrityViolationException.class);

        verify(outboxHelper, never()).enqueue(anyString(), anyString(), anyString(), any());
    }

    // ── 8. Событие без пароля ────────────────────────────────────────────────

    @Test
    @DisplayName("8. Событие auth.user.registered: userId, email, fullName, phoneNumber; пароля и хэша нет")
    void registerUser_event_hasNoPassword() {
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenReturn(saved(7L));

        registrationService.registerUser(validRequest);

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outboxHelper).enqueue(eq("auth.user.registered"), eq("7"), eq("UserRegistered"), payload.capture());

        assertThat(payload.getValue()).isInstanceOf(UserRegisteredEvent.class);
        UserRegisteredEvent event = (UserRegisteredEvent) payload.getValue();
        assertThat(event.getUserId()).isEqualTo(7L);
        assertThat(event.getEmail()).isEqualTo("ivan@example.com");
        assertThat(event.getFullName()).isEqualTo("Иван Иванов");
        assertThat(event.getPhoneNumber()).isEqualTo("+79161234567");
        assertThat(event.getRegisteredAt()).isNotNull();
        assertThat(event.toString()).doesNotContain("Password1@").doesNotContain("$2a$hashed");
        assertThat(UserRegisteredEvent.class.getDeclaredFields())
                .extracting("name").doesNotContain("password");
    }
}

