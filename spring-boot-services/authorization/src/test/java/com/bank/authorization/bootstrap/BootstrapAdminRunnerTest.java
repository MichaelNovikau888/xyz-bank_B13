package com.bank.authorization.bootstrap;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("BootstrapAdminRunner")
class BootstrapAdminRunnerTest {

    private static final String EMAIL = "Root@Example.test";
    private static final String PASSWORD = "Bootstrap-pass-1@";

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;

    private BootstrapAdminRunner runner(String email, String password) {
        return new BootstrapAdminRunner(userRepository, passwordEncoder, email, password);
    }

    @Test
    @DisplayName("Переменные не заданы → ничего не создаётся, БД не трогается, сервис стартует")
    void notConfigured_doesNothing() {
        assertThatCode(() -> runner("", "").run()).doesNotThrowAnyException();
        assertThatCode(() -> runner(null, null).run()).doesNotThrowAnyException();
        assertThatCode(() -> runner(EMAIL, "  ").run()).doesNotThrowAnyException();
        assertThatCode(() -> runner("", PASSWORD).run()).doesNotThrowAnyException();

        verifyNoInteractions(userRepository, passwordEncoder);
    }

    @Test
    @DisplayName("Уже есть ADMIN → новый не создаётся (идемпотентность)")
    void adminExists_skips() {
        when(userRepository.existsByRole("ROLE_ADMIN")).thenReturn(true);

        runner(EMAIL, PASSWORD).run();

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Нет ADMIN → создаётся ACTIVE-админ без профиля, email в нижнем регистре, пароль — хеш")
    void noAdmin_createsActiveAdmin() {
        when(userRepository.existsByRole("ROLE_ADMIN")).thenReturn(false);
        when(userRepository.existsByEmail("root@example.test")).thenReturn(false);
        when(passwordEncoder.encode(PASSWORD)).thenReturn("$2a$hashed");

        runner(EMAIL, PASSWORD).run();

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User admin = captor.getValue();
        assertThat(admin.getEmail()).isEqualTo("root@example.test");
        assertThat(admin.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(admin.getStatus()).isEqualTo("ACTIVE");
        assertThat(admin.getProfileId()).isNull();
        assertThat(admin.getPassword()).isEqualTo("$2a$hashed");
    }

    @Test
    @DisplayName("Email занят не-админом → его не «повышают», новый не создаётся")
    void emailTakenByNonAdmin_skips() {
        when(userRepository.existsByRole("ROLE_ADMIN")).thenReturn(false);
        when(userRepository.existsByEmail("root@example.test")).thenReturn(true);

        runner(EMAIL, PASSWORD).run();

        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("Параллельный старт другого инстанса (нарушение уникальности) не роняет сервис")
    void concurrentCreation_isTolerated() {
        when(userRepository.existsByRole("ROLE_ADMIN")).thenReturn(false);
        when(userRepository.existsByEmail("root@example.test")).thenReturn(false);
        when(passwordEncoder.encode(PASSWORD)).thenReturn("$2a$hashed");
        when(userRepository.save(any(User.class))).thenThrow(new DataIntegrityViolationException("duplicate"));

        assertThatCode(() -> runner(EMAIL, PASSWORD).run()).doesNotThrowAnyException();
    }
}


