package com.bank.authorization.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserDto {

    private Long id;
    private String role;
    private Long profileId;

    /**
     * Пароль только на входе (Kafka {@code user.create}/{@code user.update}). {@code WRITE_ONLY}: в любой
     * сериализации — ответы {@code user.*.response}, payload outbox, JSON аудита — поля нет, даже если
     * в DTO по ошибке попал хэш (B5, решение 7). Из {@code User} в DTO пароль не копируется
     * ({@code UserMapper.toDto}).
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    private String password;
}




