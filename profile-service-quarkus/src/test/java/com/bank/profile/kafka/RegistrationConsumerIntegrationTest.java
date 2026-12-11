package com.bank.profile.kafka;

import com.bank.profile.entity.Profile;
import com.bank.profile.outbox.OutboxEvent;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.reactive.messaging.memory.InMemoryConnector;
import io.smallrye.reactive.messaging.memory.InMemorySource;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.eclipse.microprofile.reactive.messaging.spi.Connector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Тест-контракт (B10, tasks.md §7): {@code auth.user.registered} → профиль создан → исходящее
 * {@code profile.created} с верным {@code profileId}; повтор события не создаёт второй профиль.
 *
 * <p>Канал {@code auth-user-registered-in} переключён на {@code smallrye-in-memory} (%test,
 * application.properties): событие отправляется напрямую через {@link InMemorySource}, без
 * настоящей Kafka. {@code profile.created} проверяется как строка в {@code outbox_events}
 * (сервис {@link com.bank.profile.outbox.OutboxRelayScheduler} публикует его в Kafka по расписанию
 * {@code every="2s"} — реальная доставка здесь не нужна, важен факт и содержимое записи).
 */
@QuarkusTest
@DisplayName("auth.user.registered → profile.created (контракт, B10)")
class RegistrationConsumerIntegrationTest {

    @Inject
    @Connector("smallrye-in-memory")
    InMemoryConnector connector;

    private InMemorySource<String> source;

    @BeforeEach
    @Transactional
    void setUp() {
        source = connector.source("auth-user-registered-in");
        Profile.deleteAll();
        OutboxEvent.deleteAll();
    }

    private static String registeredEventJson(long userId) {
        return """
                {"userId":%d,"email":"user%d@example.com","fullName":"Ivan Petrov","phoneNumber":"+7900%07d"}
                """.formatted(userId, userId, userId);
    }

    @Test
    @DisplayName("Новое событие — создаёт профиль и кладёт profile.created в outbox")
    void newEvent_createsProfileAndEnqueuesProfileCreated() {
        long userId = System.nanoTime();
        source.send(registeredEventJson(userId));

        await().atMost(10, SECONDS).untilAsserted(() -> {
            List<Profile> created = profilesByUserId(userId);
            assertThat(created).hasSize(1);
        });

        Long profileId = profilesByUserId(userId).get(0).getId();

        await().atMost(10, SECONDS).untilAsserted(() -> {
            List<OutboxEvent> events = outboxEventsFor(userId);
            assertThat(events).hasSize(1);
            assertThat(events.get(0).getTopic()).isEqualTo("profile.created");
            assertThat(events.get(0).getPayload())
                    .contains("\"userId\":" + userId)
                    .contains("\"profileId\":" + profileId);
        });
    }

    @Test
    @DisplayName("Повтор события — профиль не дублируется, profile.created публикуется снова")
    void repeatedEvent_doesNotDuplicateProfile_republishesProfileCreated() {
        long userId = System.nanoTime();
        String json = registeredEventJson(userId);

        source.send(json);
        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(profilesByUserId(userId)).hasSize(1));

        source.send(json);
        await().atMost(10, SECONDS).untilAsserted(() ->
                assertThat(outboxEventsFor(userId)).hasSize(2));

        // Один и тот же профиль, без дублей.
        assertThat(profilesByUserId(userId)).hasSize(1);
    }

    List<Profile> profilesByUserId(long userId) {
        return QuarkusTransaction.requiringNew()
                .call(() -> Profile.<Profile>list("userId = ?1", userId));
    }

    List<OutboxEvent> outboxEventsFor(long userId) {
        return QuarkusTransaction.requiringNew()
                .call(() -> OutboxEvent.<OutboxEvent>list("partitionKey = ?1", String.valueOf(userId)));
    }
}