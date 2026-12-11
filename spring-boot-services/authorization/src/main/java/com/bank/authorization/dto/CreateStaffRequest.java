package com.bank.authorization.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Создание сотрудника ({@code POST /api/v1/admin/users}, только ADMIN, B5).
 *
 * <p>Обязательны {@code email} (формат адреса), {@code password} (не пустой), {@code fullName} и {@code role};
 * {@code phoneNumber} необязателен. Правила пароля SPEC для сотрудника не задаёт — по умолчанию только «не пустой»
 * (вопрос владельцу: ужесточить до правил регистрации клиента?). Длины ограничены размерами колонок БД.
 * {@code role} — {@code OPERATOR} или {@code ADMIN}; {@code USER} отклоняется: клиенты появляются только через
 * регистрацию. Неизвестные поля тела (например, {@code status}, {@code profileId}) → 400: у сотрудника они
 * выставляются сервером. Email и пароль в {@code toString} не попадают.
 */
public record CreateStaffRequest(

        @NotBlank(message = "Email is required")
        @Email(message = "Invalid email format")
        @Size(max = 255, message = "Email is too long")
        String email,

        @NotBlank(message = "Password is required")
        @Size(max = 255, message = "Password is too long")
        String password,

        @NotBlank(message = "Full name is required")
        @Size(max = 255, message = "Full name is too long")
        String fullName,

        @Size(max = 20, message = "Phone number is too long")
        String phoneNumber,

        @NotBlank(message = "Role is required")
        String role) {

    @Override
    public String toString() {
        return "CreateStaffRequest[email=***, password=***, role=" + role + "]";
    }
}

