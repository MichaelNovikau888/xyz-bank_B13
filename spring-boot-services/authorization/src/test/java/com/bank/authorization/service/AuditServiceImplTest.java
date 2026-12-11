package com.bank.authorization.service;

import com.bank.authorization.dto.AuditDto;
import com.bank.authorization.dto.StaffAuditSnapshot;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.Audit;
import com.bank.authorization.entity.EntityType;
import com.bank.authorization.entity.OperationType;
import com.bank.authorization.entity.Role;
import com.bank.authorization.mapper.AuditMapper;
import com.bank.authorization.repository.AuditRepository;
import com.bank.authorization.utils.JsonUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditServiceImplTest {

    private static final Long TEST_USER_ID = 1L;
    private static final Long TEST_AUDIT_ID = 1L;
    private static final String SYSTEM_USER = "SYSTEM";

    @Mock
    private AuditRepository auditRepository;
    @Mock
    private AuditMapper auditMapper;
    @InjectMocks
    private AuditServiceImpl auditService;

    // ── helpers ──────────────────────────────────────────────────────────────

    private UserDto givenUserDto() {
        return UserDto.builder()
                .id(TEST_USER_ID)
                .role(Role.ROLE_USER.toString())
                .build();
    }

    private Audit givenAudit(OperationType operationType) {
        return Audit.builder()
                .id(TEST_AUDIT_ID)
                .entityType(EntityType.USER.name())
                .operationType(operationType.name())
                .createdBy(SYSTEM_USER)
                .entityJson(JsonUtils.toJson(givenUserDto()))
                .entityId(TEST_USER_ID)
                .createdAt(LocalDateTime.now())
                .build();
    }

    private AuditDto givenAuditDto(OperationType operationType) {
        return AuditDto.builder()
                .entityType(EntityType.USER.name())
                .operationType(operationType.name())
                .createdBy(SYSTEM_USER)
                .entityJson(JsonUtils.toJson(givenUserDto()))
                .createdAt(LocalDateTime.now())
                .build();
    }

    // ── logUserCreation ───────────────────────────────────────────────────────

    @Test
    void logUserCreation_shouldSaveAuditWithEntityId() {
        when(auditMapper.toEntity(any(AuditDto.class)))
                .thenReturn(givenAudit(OperationType.CREATE));

        auditService.logUserCreation(givenUserDto());

        ArgumentCaptor<Audit> captor = ArgumentCaptor.forClass(Audit.class);
        verify(auditRepository).save(captor.capture());

        Audit saved = captor.getValue();
        assertThat(saved.getOperationType()).isEqualTo(OperationType.CREATE.name());
        assertThat(saved.getEntityType()).isEqualTo(EntityType.USER.name());
        assertThat(saved.getCreatedBy()).isEqualTo(SYSTEM_USER);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getEntityJson()).isNotNull();
        // entity_id должен быть заполнен при создании — именно это исправляет OOM-баг
        assertThat(saved.getEntityId()).isEqualTo(TEST_USER_ID);
    }

    // ── logUserUpdate ─────────────────────────────────────────────────────────

    /**
     * Основной путь: запись аудита найдена по entity_id → обновляется.
     *
     * <p>Было: {@code auditRepository.findAll()} — O(N) по всей таблице.<br>
     * Стало: {@code auditRepository.findFirstByEntityId(userId)} — O(log N) через индекс.
     */
    @Test
    void logUserUpdate_shouldUpdateExistingAuditByEntityId() {
        Audit existingAudit = givenAudit(OperationType.CREATE);
        when(auditRepository.findFirstByEntityId(TEST_USER_ID))
                .thenReturn(Optional.of(existingAudit));

        auditService.logUserUpdate(TEST_USER_ID, givenUserDto());

        ArgumentCaptor<Audit> captor = ArgumentCaptor.forClass(Audit.class);
        verify(auditRepository).save(captor.capture());

        Audit saved = captor.getValue();
        assertThat(saved.getOperationType()).isEqualTo(OperationType.UPDATE.name());
        assertThat(saved.getModifiedBy()).isEqualTo(SYSTEM_USER);
        assertThat(saved.getModifiedAt()).isNotNull();
        assertThat(saved.getNewEntityJson()).isNotNull();
    }

    /**
     * Запись аудита не найдена (entity_id не совпадает) → save не вызывается,
     * только ERROR-лог. Сервис не должен падать.
     */
    @Test
    void logUserUpdate_shouldNotSaveWhenAuditNotFound() {
        when(auditRepository.findFirstByEntityId(TEST_USER_ID))
                .thenReturn(Optional.empty());

        auditService.logUserUpdate(TEST_USER_ID, givenUserDto());

        verify(auditRepository, never()).save(any());
    }

    /**
     * Граничный случай: userId не совпадает ни с одной записью → save не вызывается.
     */
    @Test
    void logUserUpdate_shouldNotSaveWhenUserIdNotFound() {
        when(auditRepository.findFirstByEntityId(999L))
                .thenReturn(Optional.empty());

        auditService.logUserUpdate(999L, givenUserDto());

        verify(auditRepository, never()).save(any());
    }

    // ── save ──────────────────────────────────────────────────────────────────

    @Test
    void save_shouldMapAndPersistAuditDto() {
        AuditDto dto = givenAuditDto(OperationType.UPDATE);
        Audit expected = givenAudit(OperationType.UPDATE);

        when(auditMapper.toEntity(dto)).thenReturn(expected);

        auditService.save(dto);

        verify(auditRepository).save(argThat(audit ->
                audit.getOperationType().equals(OperationType.UPDATE.name()) &&
                        audit.getEntityType().equals(EntityType.USER.name()) &&
                        audit.getCreatedBy().equals(SYSTEM_USER) &&
                        audit.getEntityJson().contains("\"id\":1") &&
                        audit.getEntityJson().contains("\"role\":\"ROLE_USER\"") &&
                        audit.getModifiedBy() == null &&
                        audit.getModifiedAt() == null &&
                        audit.getNewEntityJson() == null
        ));
    }

    // ── logStaffAction (B5: актор из токена вместо SYSTEM) ────────────────────

    @Test
    void logStaffAction_create_savesNewRecordWithActor() {
        auditService.logStaffAction(OperationType.CREATE, 50L,
                new StaffAuditSnapshot(50L, "OPERATOR", "ACTIVE", null), "1000");

        ArgumentCaptor<Audit> captor = ArgumentCaptor.forClass(Audit.class);
        verify(auditRepository).save(captor.capture());
        Audit saved = captor.getValue();
        assertThat(saved.getOperationType()).isEqualTo(OperationType.CREATE.name());
        assertThat(saved.getEntityType()).isEqualTo(EntityType.USER.name());
        assertThat(saved.getCreatedBy()).isEqualTo("1000");
        assertThat(saved.getEntityId()).isEqualTo(50L);
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getEntityJson()).contains("\"role\":\"OPERATOR\"").doesNotContain("password");
    }

    @Test
    void logStaffAction_update_updatesExistingRecordWithActor() {
        Audit existing = givenAudit(OperationType.CREATE);
        when(auditRepository.findFirstByEntityId(TEST_USER_ID)).thenReturn(Optional.of(existing));

        auditService.logStaffAction(OperationType.UPDATE, TEST_USER_ID,
                new StaffAuditSnapshot(TEST_USER_ID, "ADMIN", "ACTIVE", null), "1000");

        verify(auditRepository).save(existing);
        assertThat(existing.getOperationType()).isEqualTo(OperationType.UPDATE.name());
        assertThat(existing.getCreatedBy()).isEqualTo(SYSTEM_USER); // автор исходной записи не меняется
        assertThat(existing.getModifiedBy()).isEqualTo("1000");
        assertThat(existing.getModifiedAt()).isNotNull();
        assertThat(existing.getNewEntityJson()).contains("\"role\":\"ADMIN\"");
    }

    @Test
    void logStaffAction_update_withoutExistingRecord_createsOneWithActor() {
        when(auditRepository.findFirstByEntityId(999L)).thenReturn(Optional.empty());

        auditService.logStaffAction(OperationType.UPDATE, 999L,
                new StaffAuditSnapshot(999L, "USER", "BLOCKED", 5L), "1000");

        ArgumentCaptor<Audit> captor = ArgumentCaptor.forClass(Audit.class);
        verify(auditRepository).save(captor.capture());
        assertThat(captor.getValue().getOperationType()).isEqualTo(OperationType.UPDATE.name());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo("1000");
        assertThat(captor.getValue().getEntityId()).isEqualTo(999L);
        assertThat(captor.getValue().getEntityJson()).contains("\"status\":\"BLOCKED\"");
    }
}

