package com.bank.authorization.dto;

/**
 * Пользователь в ответах {@code /api/v1/admin/users}. Хэша пароля в типе нет по построению.
 *
 * @param role   {@code USER}, {@code OPERATOR} или {@code ADMIN} (без префикса {@code ROLE_})
 * @param status {@code PENDING_PROFILE}, {@code ACTIVE}, {@code BLOCKED} (или устаревший {@code PENDING_VERIFICATION})
 */
public record StaffUserResponse(Long id, String email, String fullName, String phoneNumber,
                                String role, String status, Long profileId) {
}

