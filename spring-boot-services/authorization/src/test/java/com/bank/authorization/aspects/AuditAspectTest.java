package com.bank.authorization.aspects;

import com.bank.authorization.dto.UserDto;
import com.bank.authorization.service.AuditService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuditAspectTest {

    @Mock
    private AuditService auditService;

    @InjectMocks
    private AuditAspect auditAspect;

    // ── logSave ───────────────────────────────────────────────────────────────

    @Test
    void logSave_whenResultIsUserDto_callsLogUserCreation() {
        UserDto userDto = new UserDto();
        userDto.setProfileId(1L);

        auditAspect.logSave(userDto);

        verify(auditService).logUserCreation(userDto);
    }

    @Test
    void logSave_whenResultIsNull_doesNotCallAuditService() {
        auditAspect.logSave(null);

        verifyNoInteractions(auditService);
    }

    @Test
    void logSave_whenResultIsNotUserDto_doesNotCallAuditService() {
        auditAspect.logSave("not a UserDto");

        verifyNoInteractions(auditService);
    }

    // ── logUpdate ─────────────────────────────────────────────────────────────

    @Test
    void logUpdate_whenResultIsUserDto_callsLogUserUpdate() {
        UserDto userDto = new UserDto();
        userDto.setProfileId(42L);

        auditAspect.logUpdate(userDto);

        verify(auditService).logUserUpdate(userDto.getId(), userDto);
    }

    @Test
    void logUpdate_whenResultIsNull_doesNotCallAuditService() {
        auditAspect.logUpdate(null);

        verifyNoInteractions(auditService);
    }

    @Test
    void logUpdate_whenResultIsNotUserDto_doesNotCallAuditService() {
        auditAspect.logUpdate(42L);

        verifyNoInteractions(auditService);
    }
}


