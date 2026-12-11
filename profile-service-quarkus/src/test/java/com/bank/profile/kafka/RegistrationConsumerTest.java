package com.bank.profile.kafka;

import com.bank.profile.dto.UserRegisteredEvent;
import com.bank.profile.entity.Profile;
import com.bank.profile.kafka.consumer.RegistrationConsumer;
import com.bank.profile.outbox.OutboxEvent;
import com.bank.profile.outbox.OutboxRepository;
import com.bank.profile.repository.ProfileRepository;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.sql.SQLException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты {@link RegistrationConsumer} (B10): идемпотентность и гонка по {@code user_id},
 * без реальной Kafka и БД — {@link ProfileRepository} и {@link OutboxRepository} замоканы
 * (образец — {@code ProfileConsumerTest}).
 *
 * <p>{@code QuarkusTransaction.requiringNew()} в проверяемом коде не трогает реальный
 * EntityManager (репозитории замоканы), поэтому полноценный {@code @QuarkusTest} не обязателен
 * по сути теста, но нужен для рабочего JTA-контекста транзакций — без него
 * {@code QuarkusTransaction} не находит менеджера транзакций.
 */
@QuarkusTest
class RegistrationConsumerTest {

    @InjectMock
    ProfileRepository profileRepository;

    @InjectMock
    OutboxRepository outboxRepository;

    @Inject
    RegistrationConsumer consumer;

    private static UserRegisteredEvent event(Long userId) {
        UserRegisteredEvent e = new UserRegisteredEvent();
        e.setUserId(userId);
        e.setEmail("user" + userId + "@example.com");
        e.setFullName("Ivan Petrov");
        e.setPhoneNumber("+79001112233");
        return e;
    }

    private static Profile profileWithId(Long userId, Long id) {
        Profile p = new Profile();
        p.setUserId(userId);
        p.setId(id);
        return p;
    }

    // ── валидация ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("null-событие — пропущено без взаимодействий")
    void nullEvent_isSkipped() {
        consumer.onUserRegistered(null);
        verifyNoInteractions(profileRepository, outboxRepository);
    }

    @Test
    @DisplayName("userId == null — пропущено без взаимодействий")
    void nullUserId_isSkipped() {
        consumer.onUserRegistered(event(null));
        verifyNoInteractions(profileRepository, outboxRepository);
    }

    @Test
    @DisplayName("userId <= 0 — пропущено без взаимодействий")
    void nonPositiveUserId_isSkipped() {
        consumer.onUserRegistered(event(0L));
        consumer.onUserRegistered(event(-5L));
        verifyNoInteractions(profileRepository, outboxRepository);
    }

    // ── новый пользователь ────────────────────────────────────────────────────

    @Test
    @DisplayName("новый userId — создаёт профиль и кладёт profile.created в outbox")
    void newUser_createsProfileAndEnqueuesProfileCreated() {
        when(profileRepository.findByUserId(100L)).thenReturn(Optional.empty());
        doAnswer(inv -> {
            Profile p = inv.getArgument(0);
            p.setId(55L); // имитирует IDENTITY-генерацию id при persist()
            return null;
        }).when(profileRepository).persist(any(Profile.class));

        consumer.onUserRegistered(event(100L));

        ArgumentCaptor<Profile> profileCaptor = ArgumentCaptor.forClass(Profile.class);
        verify(profileRepository).persist(profileCaptor.capture());
        assertThat(profileCaptor.getValue().getUserId()).isEqualTo(100L);
        assertThat(profileCaptor.getValue().getEmail()).isEqualTo("user100@example.com");
        assertThat(profileCaptor.getValue().getPhoneNumber()).isEqualTo("+79001112233");

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).persist(outboxCaptor.capture());
        OutboxEvent outbox = outboxCaptor.getValue();
        assertThat(outbox.getTopic()).isEqualTo("profile.created");
        assertThat(outbox.getPartitionKey()).isEqualTo("100");
        assertThat(outbox.getPayload())
                .contains("\"userId\":100")
                .contains("\"profileId\":55")
                .doesNotContain("JsonSerializer");
    }

    // ── повторная доставка (идемпотентность) ──────────────────────────────────

    @Test
    @DisplayName("userId уже есть — профиль не создаётся повторно, profile.created публикуется снова")
    void existingUser_doesNotDuplicateProfile_republishesProfileCreated() {
        Profile existing = profileWithId(200L, 77L);
        when(profileRepository.findByUserId(200L)).thenReturn(Optional.of(existing));

        consumer.onUserRegistered(event(200L));

        verify(profileRepository, never()).persist(any(Profile.class));
        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).persist(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().getPayload())
                .contains("\"userId\":200")
                .contains("\"profileId\":77");
    }

    // ── гонка двух одинаковых событий ─────────────────────────────────────────

    @Test
    @DisplayName("гонка: нарушение уникального user_id — перечитать профиль и опубликовать profile.created")
    void raceOnUniqueUserId_republishesProfileCreatedForWinner() {
        Profile winner = profileWithId(300L, 88L);
        when(profileRepository.findByUserId(300L))
                .thenReturn(Optional.empty())       // первая проверка: профиля ещё нет
                .thenReturn(Optional.of(winner));   // после конфликта: другой поток уже вставил

        doThrow(new ConstraintViolationException(
                "duplicate user_id", new SQLException("duplicate key"), "idx_profile_user_id"))
                .when(profileRepository).persist(any(Profile.class));

        consumer.onUserRegistered(event(300L));

        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).persist(outboxCaptor.capture());
        assertThat(outboxCaptor.getValue().getPayload())
                .contains("\"userId\":300")
                .contains("\"profileId\":88");
    }

    @Test
    @DisplayName("гонка: если профиль не находится и после конфликта — исключение не глотается")
    void raceWithoutWinnerFound_rethrowsOriginalException() {
        when(profileRepository.findByUserId(400L)).thenReturn(Optional.empty());
        ConstraintViolationException failure = new ConstraintViolationException(
                "duplicate user_id", new SQLException("duplicate key"), "idx_profile_user_id");
        doThrow(failure).when(profileRepository).persist(any(Profile.class));

        org.junit.jupiter.api.Assertions.assertThrows(ConstraintViolationException.class,
                () -> consumer.onUserRegistered(event(400L)));

        verifyNoInteractions(outboxRepository);
    }
}