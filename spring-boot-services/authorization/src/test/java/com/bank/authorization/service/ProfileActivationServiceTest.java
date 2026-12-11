package com.bank.authorization.service;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.ProfileActivationService.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoMoreInteractions;

/**
 * Ветвление {@link ProfileActivationService} при разных ответах условного UPDATE (сам UPDATE проверяет
 * {@code ProfileCreatedIntegrationTest} на настоящем PostgreSQL).
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ProfileActivationService — unit tests")
class ProfileActivationServiceTest {

    private static final long USER_ID = 11L;
    private static final long PROFILE_ID = 500L;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private ProfileActivationService service;

    private User user(String status, Long profileId) {
        User user = new User();
        user.setId(USER_ID);
        user.setStatus(status);
        user.setProfileId(profileId);
        return user;
    }

    @Test
    @DisplayName("UPDATE изменил строку → ACTIVATED, больше ничего не читаем")
    void activated() {
        when(userRepository.activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE")).thenReturn(1);

        assertThat(service.activate(USER_ID, PROFILE_ID)).isEqualTo(Result.ACTIVATED);

        verify(userRepository).activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    @DisplayName("Неизвестный userId → UNKNOWN_USER, без исключения")
    void unknownUser_isSkippedWithoutException() {
        when(userRepository.activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE")).thenReturn(0);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());

        assertThat(service.activate(USER_ID, PROFILE_ID)).isEqualTo(Result.UNKNOWN_USER);
    }

    @Test
    @DisplayName("Повторная доставка: уже ACTIVE с тем же профилем → ALREADY_ACTIVE")
    void repeatedDelivery_isAlreadyActive() {
        when(userRepository.activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE")).thenReturn(0);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user("ACTIVE", PROFILE_ID)));

        assertThat(service.activate(USER_ID, PROFILE_ID)).isEqualTo(Result.ALREADY_ACTIVE);
    }

    @Test
    @DisplayName("Заблокированный пользователь → NOT_APPLICABLE (в ACTIVE не возвращается)")
    void blockedUser_isNotApplicable() {
        when(userRepository.activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE")).thenReturn(0);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user("BLOCKED", PROFILE_ID)));

        assertThat(service.activate(USER_ID, PROFILE_ID)).isEqualTo(Result.NOT_APPLICABLE);
    }

    @Test
    @DisplayName("У пользователя уже другой профиль → NOT_APPLICABLE (чужой профиль не перезаписывается)")
    void otherProfile_isNotApplicable() {
        when(userRepository.activateProfile(USER_ID, PROFILE_ID, "PENDING_PROFILE", "ACTIVE")).thenReturn(0);
        when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user("PENDING_PROFILE", 999L)));

        assertThat(service.activate(USER_ID, PROFILE_ID)).isEqualTo(Result.NOT_APPLICABLE);
    }
}

