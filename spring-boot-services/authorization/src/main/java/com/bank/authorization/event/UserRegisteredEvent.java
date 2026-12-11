package com.bank.authorization.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Событие «пользователь зарегистрировался».
 *
 * <p>Публикуется в топик {@code auth.user.registered} через outbox (в одной транзакции с созданием
 * пользователя). Пароля и его хэша в payload нет (SPEC §0 п. 8). Потребители:
 * <ul>
 *   <li>notification-service — отправляет приветственное письмо (подтверждения email нет)</li>
 *   <li>profile-service — создаёт профиль клиента и отвечает событием {@code profile.created}</li>
 *   <li>account-service — создаёт первичный счёт</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserRegisteredEvent {

    private Long   userId;
    private String email;
    private String fullName;
    private String phoneNumber;
    private LocalDateTime registeredAt;
}

