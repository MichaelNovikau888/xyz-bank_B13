package com.bank.authorization.listener;

import com.bank.authorization.service.ProfileActivationService;
import com.bank.authorization.service.ProfileActivationService.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Слушатель {@code profile.created} без брокера: метод вызывается напрямую.
 * Активация и её идемпотентность — {@code ProfileActivationServiceTest} и {@code ProfileCreatedIntegrationTest}.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ProfileCreatedListener — unit tests")
class ProfileCreatedListenerTest {

    @Mock
    private ProfileActivationService activationService;

    private ProfileCreatedListener listener;

    @BeforeEach
    void setUp() {
        listener = new ProfileCreatedListener(new ObjectMapper(), activationService);
    }

    @Test
    @DisplayName("Первая доставка: {userId, profileId, createdAt} → activate(userId, profileId)")
    void validPayload_activatesUser() {
        when(activationService.activate(5L, 100L)).thenReturn(Result.ACTIVATED);

        listener.onProfileCreated("{\"userId\":5,\"profileId\":100,\"createdAt\":\"2026-12-05T10:00:00\"}");

        verify(activationService).activate(5L, 100L);
    }

    @Test
    @DisplayName("Повторная доставка: сервис вызывается снова, результат ALREADY_ACTIVE — без исключения")
    void repeatedPayload_isDelegatedAgain() {
        when(activationService.activate(5L, 100L)).thenReturn(Result.ALREADY_ACTIVE);

        assertThatCode(() -> {
            listener.onProfileCreated("{\"userId\":5,\"profileId\":100}");
            listener.onProfileCreated("{\"userId\":5,\"profileId\":100}");
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Неизвестный userId: сервис ответил UNKNOWN_USER → слушатель не бросает исключение")
    void unknownUser_doesNotThrow() {
        when(activationService.activate(404L, 1L)).thenReturn(Result.UNKNOWN_USER);

        assertThatCode(() -> listener.onProfileCreated("{\"userId\":404,\"profileId\":1}"))
                .doesNotThrowAnyException();

        verify(activationService).activate(404L, 1L);
    }

    @Test
    @DisplayName("Не JSON, пустое тело и null → пропуск без исключения и без вызова сервиса")
    void unreadablePayload_isSkipped() {
        assertThatCode(() -> {
            listener.onProfileCreated("not a json");
            listener.onProfileCreated("");
            listener.onProfileCreated(null);
        }).doesNotThrowAnyException();

        verify(activationService, never()).activate(anyLong(), anyLong());
    }

    @Test
    @DisplayName("Нет userId или profileId, либо они не положительные → пропуск")
    void incompletePayload_isSkipped() {
        assertThatCode(() -> {
            listener.onProfileCreated("{\"profileId\":100}");
            listener.onProfileCreated("{\"userId\":5}");
            listener.onProfileCreated("{\"userId\":0,\"profileId\":100}");
            listener.onProfileCreated("{\"userId\":5,\"profileId\":-1}");
            listener.onProfileCreated("{\"userId\":\"abc\",\"profileId\":100}");
        }).doesNotThrowAnyException();

        verify(activationService, never()).activate(anyLong(), anyLong());
    }
}

