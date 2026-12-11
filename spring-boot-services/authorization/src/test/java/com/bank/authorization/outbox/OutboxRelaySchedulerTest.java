package com.bank.authorization.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxRelaySchedulerTest {

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, String> stringKafkaTemplate;

    @InjectMocks
    private OutboxRelayScheduler scheduler;

    private OutboxEvent pendingEvent;

    @BeforeEach
    void setUp() {
        pendingEvent = new OutboxEvent();
        pendingEvent.setId(1L);
        pendingEvent.setTopic("external.user.create");
        pendingEvent.setPartitionKey("user-1");
        pendingEvent.setEventType("UserCreated");
        pendingEvent.setPayload("{\"userId\":1}");
        pendingEvent.setCreatedAt(LocalDateTime.now().minusSeconds(3));
        pendingEvent.setAttempts(0);
    }

    @Test
    void relay_whenNoPendingEvents_doesNothing() {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of());

        scheduler.relay();

        verifyNoInteractions(stringKafkaTemplate);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void relay_successfulSend_marksSentAtAndSaves() {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent));
        doReturn(CompletableFuture.completedFuture(null))
                .when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        assertThat(pendingEvent.getSentAt()).isNotNull();
        assertThat(pendingEvent.getAttempts()).isEqualTo(0);
        verify(outboxRepository).save(pendingEvent);
    }

    @Test
    void relay_kafkaFailure_incrementsAttemptsWithoutMarkingSentAt() {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent));
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("broker down"));
        doReturn(failed).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        assertThat(pendingEvent.getSentAt()).isNull();
        assertThat(pendingEvent.getAttempts()).isEqualTo(1);
        verify(outboxRepository).save(pendingEvent);
    }

    @Test
    void relay_multipleEvents_allProcessed() {
        OutboxEvent event2 = new OutboxEvent();
        event2.setId(2L);
        event2.setTopic("external.user.update");
        event2.setPartitionKey("user-2");
        event2.setEventType("UserUpdated");
        event2.setPayload("{\"userId\":2}");
        event2.setCreatedAt(LocalDateTime.now());
        event2.setAttempts(1);

        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent, event2));
        doReturn(CompletableFuture.completedFuture(null))
                .when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        verify(stringKafkaTemplate, times(2)).send(anyString(), anyString(), anyString());
        verify(outboxRepository, times(2)).save(any(OutboxEvent.class));
        assertThat(pendingEvent.getSentAt()).isNotNull();
        assertThat(event2.getSentAt()).isNotNull();
    }

    @Test
    void relay_pollingIntervalComesFromProperty_andDefaultsTo500ms() throws Exception {
        Scheduled scheduled = OutboxRelayScheduler.class.getMethod("relay").getAnnotation(Scheduled.class);

        assertThat(scheduled.fixedDelayString()).isEqualTo("${outbox.relay.fixed-delay-ms:500}");
        assertThat(scheduled.fixedDelay()).isEqualTo(-1L); // числовое значение не задано
    }
}

