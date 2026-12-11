package com.bank.profile.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * Входящее событие {@code auth.user.registered} (SPEC §4.5, B10): пользователь зарегистрировался
 * в authorization. profile-service создаёт профиль клиента и отвечает {@code profile.created}.
 *
 * <p>Пароля и его хэша в событии нет. Поле {@code registeredAt} (и любые другие, которых здесь нет)
 * игнорируются: этот класс не предназначен для полного зеркалирования события authorization,
 * только для полей, нужных для создания профиля.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class UserRegisteredEvent {

    private Long userId;
    private String email;
    private String fullName;
    private String phoneNumber;
}