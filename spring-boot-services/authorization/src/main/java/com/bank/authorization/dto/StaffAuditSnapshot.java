package com.bank.authorization.dto;

/**
 * Снимок учётной записи для JSON аудита действий персонала (B5): только идентификатор, роль, статус и профиль.
 * Ни пароля, ни email, ни телефона.
 */
public record StaffAuditSnapshot(Long id, String role, String status, Long profileId) {
}

