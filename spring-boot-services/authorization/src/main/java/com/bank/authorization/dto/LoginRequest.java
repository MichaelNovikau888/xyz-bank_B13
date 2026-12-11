package com.bank.authorization.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Запрос входа по email и паролю. Пароль в {@code toString} не попадает. */
public record LoginRequest(
        @NotBlank(message = "Email is required")
        @Size(max = 255, message = "Email is too long")
        String email,

        @NotBlank(message = "Password is required")
        @Size(max = 255, message = "Password is too long")
        String password) {

    @Override
    public String toString() {
        return "LoginRequest[email=***, password=***]";
    }
}


