package com.bank.authorization.dto;

import jakarta.validation.constraints.NotBlank;

/** Смена статуса учётной записи: {@code ACTIVE} или {@code BLOCKED} (проверяет {@code AdminUserService}). */
public record ChangeStatusRequest(@NotBlank(message = "Status is required") String status) {
}

