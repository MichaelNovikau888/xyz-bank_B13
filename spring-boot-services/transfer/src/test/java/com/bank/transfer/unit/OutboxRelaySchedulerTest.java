package com.bank.transfer.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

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
        pendingEvent = OutboxEvent.builder()
                .id(1L)
                .topic("history.transfer")
                .partitionKey("transfer-1")
                .eventType("AccountTransferCreated")
                .payload("{\"transferId\":1,\"amount\":5000}")
                .createdAt(LocalDateTime.now().minusSeconds(2))
                .attempts(0)
                .build();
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
        failed.completeExceptionally(new RuntimeException("Kafka unavailable"));
        doReturn(failed).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        assertThat(pendingEvent.getSentAt()).isNull();
        assertThat(pendingEvent.getAttempts()).isEqualTo(1);
        verify(outboxRepository).save(pendingEvent);
    }

    @Test
    void relay_multipleEvents_allProcessed() {
        OutboxEvent event2 = OutboxEvent.builder()
                .id(2L)
                .topic("notification.transfer")
                .partitionKey("transfer-2")
                .eventType("CardTransferCreated")
                .payload("{\"transferId\":2,\"amount\":1000}")
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build();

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
    void relay_eventWithExistingAttempts_incrementsCorrectly() {
        pendingEvent.setAttempts(3);
        when(outboxRepository.findPendingEvents()).thenReturn(List.of(pendingEvent));
        CompletableFuture<Void> failed = new CompletableFuture<>();
        failed.completeExceptionally(new RuntimeException("timeout"));
        doReturn(failed).when(stringKafkaTemplate).send(anyString(), anyString(), anyString());

        scheduler.relay();

        assertThat(pendingEvent.getAttempts()).isEqualTo(4);
        assertThat(pendingEvent.getSentAt()).isNull();
    }
}


