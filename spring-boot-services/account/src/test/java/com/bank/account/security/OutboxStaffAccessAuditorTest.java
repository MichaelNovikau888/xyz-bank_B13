package com.bank.account.security;

import com.bank.account.outbox.OutboxEvent;
import com.bank.account.outbox.OutboxRepository;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты OutboxStaffAccessAuditor account (B7, SPEC §4.4): запись в outbox, топик {@code staff.access},
 * ключ партиции = targetProfileId, fail-closed при сбое БД.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutboxStaffAccessAuditor")
class OutboxStaffAccessAuditorTest {

    private static final BankPrincipal OPERATOR =
            new BankPrincipal("operator-9000", null, Set.of(Role.OPERATOR));

    @Mock
    private OutboxRepository outboxRepository;

    private ObjectMapper objectMapper;
    private OutboxStaffAccessAuditor auditor;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        auditor = new OutboxStaffAccessAuditor(outboxRepository, objectMapper);
    }

    @Test
    @DisplayName("пишет событие в outbox: топик staff.access, ключ = targetProfileId, payload по §4.4")
    void record_enqueuesStaffAccessEvent() throws Exception {
        auditor.record(OPERATOR, "GET /api/v1/clients/{profileId}/accounts",
                "/api/v1/clients/2002/accounts", 2002L);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(captor.capture());
        OutboxEvent saved = captor.getValue();

        assertThat(saved.getTopic()).isEqualTo("staff.access");
        assertThat(saved.getPartitionKey()).isEqualTo("2002");
        assertThat(saved.getEventType()).isEqualTo("StaffAccess");
        assertThat(saved.getAttempts()).isZero();
        assertThat(saved.getSentAt()).isNull();

        JsonNode payload = objectMapper.readTree(saved.getPayload());
        assertThat(payload.path("actorUserId").asText()).isEqualTo("operator-9000");
        assertThat(payload.path("actorRole").asText()).isEqualTo("OPERATOR");
        assertThat(payload.path("action").asText()).isEqualTo("GET /api/v1/clients/{profileId}/accounts");
        assertThat(payload.path("resource").asText()).isEqualTo("/api/v1/clients/2002/accounts");
        assertThat(payload.path("targetProfileId").asLong()).isEqualTo(2002L);
        assertThat(payload.hasNonNull("at")).isTrue();
    }

    @Test
    @DisplayName("владелец неизвестен (null): событие всё равно пишется, ключ партиции пуст")
    void record_nullTarget_stillRecorded() {
        auditor.record(OPERATOR, "GET /api/v1/accounts/{id}", "/api/v1/accounts/1", null);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(captor.capture());
        assertThat(captor.getValue().getPartitionKey()).isNull();
        assertThat(captor.getValue().getTopic()).isEqualTo("staff.access");
    }

    @Test
    @DisplayName("роль в событии: у обладателя обеих ролей — ADMIN")
    void record_adminWins() throws Exception {
        BankPrincipal both = new BankPrincipal("admin-1", null, Set.of(Role.OPERATOR, Role.ADMIN));

        auditor.record(both, "GET /x", "/x", 1L);

        ArgumentCaptor<OutboxEvent> captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository).save(captor.capture());
        assertThat(objectMapper.readTree(captor.getValue().getPayload()).path("actorRole").asText())
                .isEqualTo("ADMIN");
    }

    @Test
    @DisplayName("fail-closed: сбой записи в outbox не глотается")
    void record_repositoryFailure_propagates() {
        when(outboxRepository.save(any(OutboxEvent.class))).thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> auditor.record(OPERATOR, "GET /x", "/x", 1L))
                .isInstanceOf(IllegalStateException.class);
    }
}


