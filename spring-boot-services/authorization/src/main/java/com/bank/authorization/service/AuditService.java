package com.bank.authorization.service;

import com.bank.authorization.dto.AuditDto;
import com.bank.authorization.dto.UserDto;
import com.bank.authorization.entity.OperationType;

public interface AuditService {
    void save(AuditDto auditDto);
    void logUserCreation(UserDto userDto);
    void logUserUpdate(Long userId, UserDto userDto);

    /**
     * Действие сотрудника над учётной записью (B5): создание, смена роли или статуса через
     * {@code /api/v1/admin/users}. Актор — пользователь из токена ({@code sub}), а не {@code SYSTEM}.
     *
     * <p>{@code CREATE} — новая запись аудита. {@code UPDATE} — обновляет существующую запись пользователя
     * (механизм прежний: одна запись на сущность), а если её нет (клиент из регистрации никогда не попадал в
     * аудит) — создаёт запись с операцией {@code UPDATE}.
     *
     * @param snapshot состояние учётной записи после действия; сериализуется в JSON аудита, поэтому не должно
     *                 содержать пароль и хэш ({@code StaffAuditSnapshot})
     */
    void logStaffAction(OperationType operation, Long userId, Object snapshot, String actor);
}




