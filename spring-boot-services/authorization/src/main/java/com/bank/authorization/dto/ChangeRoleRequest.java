package com.bank.authorization.dto;

import jakarta.validation.constraints.NotBlank;

/** Смена роли сотрудника: {@code OPERATOR} или {@code ADMIN} (проверяет {@code AdminUserService}). */
public record ChangeRoleRequest(@NotBlank(message = "Role is required") String role) {
}

