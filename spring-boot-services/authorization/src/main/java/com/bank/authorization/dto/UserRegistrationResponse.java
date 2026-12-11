package com.bank.authorization.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Ответ на запрос регистрации клиента.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserRegistrationResponse {

    /** Идентификатор созданного пользователя. */
    private Long userId;

    /** Email зарегистрированного пользователя (в едином виде: без пробелов, в нижнем регистре). */
    private String email;

    /** Сообщение для отображения пользователю. */
    private String message;
}

