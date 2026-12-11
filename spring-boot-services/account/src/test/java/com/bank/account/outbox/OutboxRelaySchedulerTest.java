package com.bank.account.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.util.concurrent.SettableListenableFuture;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
        pendingEvent = OutboxEvent.builder()
                .id(1L)
                .topic("external.account.create")
                .partitionKey("42")
                .eventType("AccountCreated")
                .payload("{\"id\":42}")
                .createdAt(LocalDateTime.now().minusSeconds(10))
                .attempts(0)
                .build();
    }

    @Test
    void relay_whenNoPendingEvents_doesNothing() {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of());

        scheduler.relay();

        verify(outboxRepository).findPendingEvents();
        verifyNoInteractions(stringKafkaTemplate);
        verify(outboxRepository, never()).save(any());
    }

    @Test
    void relay_whenPendingEventExists_sendsToKafkaAndMarksSentAt() throws Exception {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent));
        var future = CompletableFuture.completedFuture(null);
        doReturn(future).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        verify(stringKafkaTemplate).send("external.account.create", "42", "{\"id\":42}");
        assertThat(pendingEvent.getSentAt()).isNotNull();
        assertThat(pendingEvent.getAttempts()).isEqualTo(0);
        verify(outboxRepository).save(pendingEvent);
    }

    @Test
    void relay_whenKafkaSendFails_incrementsAttemptsAndSaves() throws Exception {
        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent));
        var failedFuture = new CompletableFuture<Void>();
        failedFuture.completeExceptionally(new RuntimeException("Kafka unavailable"));
        doReturn(failedFuture).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        assertThat(pendingEvent.getSentAt()).isNull();
        assertThat(pendingEvent.getAttempts()).isEqualTo(1);
        verify(outboxRepository).save(pendingEvent);
    }

    @Test
    void relay_whenMultiplePendingEvents_processesAll() throws Exception {
        OutboxEvent event2 = OutboxEvent.builder()
                .id(2L)
                .topic("external.account.update")
                .partitionKey("43")
                .eventType("AccountUpdated")
                .payload("{\"id\":43}")
                .createdAt(LocalDateTime.now().minusSeconds(5))
                .attempts(0)
                .build();

        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent, event2));
        var future = CompletableFuture.completedFuture(null);
        doReturn(future).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        verify(stringKafkaTemplate, times(2)).send(anyString(), anyString(), anyString());
        verify(outboxRepository, times(2)).save(any(OutboxEvent.class));
        assertThat(pendingEvent.getSentAt()).isNotNull();
        assertThat(event2.getSentAt()).isNotNull();
    }

    @Test
    void relay_whenSecondEventFails_firstIsStillSent() throws Exception {
        OutboxEvent event2 = OutboxEvent.builder()
                .id(2L)
                .topic("external.account.update")
                .partitionKey("43")
                .eventType("AccountUpdated")
                .payload("{\"id\":43}")
                .createdAt(LocalDateTime.now())
                .attempts(2)
                .build();

        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent, event2));
        var successFuture = CompletableFuture.completedFuture(null);
        var failFuture = new CompletableFuture<Void>();
        failFuture.completeExceptionally(new RuntimeException("timeout"));

        doReturn(successFuture).when(stringKafkaTemplate).send("external.account.create", "42", "{\"id\":42}");
        doReturn(failFuture).when(stringKafkaTemplate).send("external.account.update", "43", "{\"id\":43}");

        scheduler.relay();

        assertThat(pendingEvent.getSentAt()).isNotNull();
        assertThat(event2.getSentAt()).isNull();
        assertThat(event2.getAttempts()).isEqualTo(3);
    }
}


