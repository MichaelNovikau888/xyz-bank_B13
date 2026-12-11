package com.bank.authorization.securirty;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.security.AccountState;
import com.bank.authorization.security.BankUserDetails;
import com.bank.authorization.security.CustomUserDetailsService;
import com.bank.security.Role;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("CustomUserDetailsService — вход по email")
class CustomUserDetailsServiceTest {

    private static final String EMAIL = "ivan@example.test";

    @InjectMocks
    private CustomUserDetailsService service;

    @Mock
    private UserRepository userRepository;

    private User user(String role, Long profileId, String status) {
        User user = new User();
        user.setId(7L);
        user.setEmail(EMAIL);
        user.setPassword("$2a$hash");
        user.setRole(role);
        user.setProfileId(profileId);
        user.setStatus(status);
        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(user));
        return user;
    }

    private BankUserDetails load() {
        return (BankUserDetails) service.loadUserByUsername(EMAIL);
    }

    @Test
    @DisplayName("Ищет по email в нижнем регистре без пробелов")
    void lookupUsesNormalizedEmail() {
        user("ROLE_USER", 1L, "ACTIVE");

        service.loadUserByUsername("  IVAN@Example.TEST ");

        verify(userRepository).findByEmail(EMAIL);
    }

    @Test
    @DisplayName("ACTIVE клиент с профилем: enabled, ROLE_USER, пароль и id из БД")
    void activeUser_isEnabled() {
        user("ROLE_USER", 100L, "ACTIVE");

        BankUserDetails details = load();

        assertThat(details.isEnabled()).isTrue();
        assertThat(details.isAccountNonLocked()).isTrue();
        assertThat(details.getState()).isEqualTo(AccountState.ACTIVE);
        assertThat(details.getRole()).isEqualTo(Role.USER);
        assertThat(details.getPassword()).isEqualTo("$2a$hash");
        assertThat(details.getUserId()).isEqualTo(7L);
        assertThat(details.getProfileId()).isEqualTo(100L);
        assertThat(details.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
    }

    @Test
    @DisplayName("ACTIVE оператор и администратор без профиля: enabled")
    void activeStaffWithoutProfile_isEnabled() {
        user("ROLE_OPERATOR", null, "ACTIVE");
        assertThat(load().isEnabled()).isTrue();
        assertThat(load().getRole()).isEqualTo(Role.OPERATOR);
    }

    @Test
    @DisplayName("ACTIVE администратор без профиля: enabled, ROLE_ADMIN")
    void activeAdminWithoutProfile_isEnabled() {
        user("ROLE_ADMIN", null, "ACTIVE");

        BankUserDetails details = load();

        assertThat(details.isEnabled()).isTrue();
        assertThat(details.getAuthorities()).extracting("authority").containsExactly("ROLE_ADMIN");
    }

    @Test
    @DisplayName("PENDING_PROFILE и PENDING_VERIFICATION → PROFILE_PENDING, не enabled")
    void pendingStatuses_areProfilePending() {
        user("ROLE_USER", null, "PENDING_PROFILE");
        assertThat(load().getState()).isEqualTo(AccountState.PROFILE_PENDING);
        assertThat(load().isEnabled()).isFalse();

        user("ROLE_USER", 0L, "PENDING_VERIFICATION");
        assertThat(load().getState()).isEqualTo(AccountState.PROFILE_PENDING);
        assertThat(load().isEnabled()).isFalse();
    }

    @Test
    @DisplayName("ACTIVE клиент без профиля → PROFILE_PENDING (токен USER без profileId выпустить нельзя)")
    void activeUserWithoutProfile_isProfilePending() {
        user("ROLE_USER", null, "ACTIVE");

        assertThat(load().getState()).isEqualTo(AccountState.PROFILE_PENDING);
        assertThat(load().isEnabled()).isFalse();
    }

    @Test
    @DisplayName("BLOCKED → BLOCKED, не enabled и заблокирован")
    void blocked_isBlocked() {
        user("ROLE_USER", 1L, "BLOCKED");

        BankUserDetails details = load();

        assertThat(details.getState()).isEqualTo(AccountState.BLOCKED);
        assertThat(details.isEnabled()).isFalse();
        assertThat(details.isAccountNonLocked()).isFalse();
    }

    @Test
    @DisplayName("Нет статуса, неизвестный статус или неизвестная роль → DISABLED")
    void unknownStatusOrRole_isDisabled() {
        user("ROLE_USER", 1L, null);
        assertThat(load().getState()).isEqualTo(AccountState.DISABLED);

        user("ROLE_USER", 1L, "SOMETHING_ELSE");
        assertThat(load().getState()).isEqualTo(AccountState.DISABLED);

        user("ROLE_SUPERUSER", 1L, "ACTIVE");
        BankUserDetails details = load();
        assertThat(details.getState()).isEqualTo(AccountState.DISABLED);
        assertThat(details.isEnabled()).isFalse();
        assertThat(details.getAuthorities()).isEmpty();
    }

    @Test
    @DisplayName("Пользователя нет → UsernameNotFoundException")
    void unknownEmail_throws() {
        when(userRepository.findByEmail("nobody@example.test")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadUserByUsername("nobody@example.test"))
                .isInstanceOf(UsernameNotFoundException.class);
    }

    @Test
    @DisplayName("toString не содержит ни пароля, ни email")
    void toStringHasNoSecrets() {
        user("ROLE_USER", 1L, "ACTIVE");

        assertThat(load().toString()).doesNotContain("$2a$hash").doesNotContain(EMAIL);
    }
}


