package com.bank.profile.dto;

import java.time.LocalDateTime;

/**
 * Исходящее событие {@code profile.created} (SPEC §4.5, B10): профиль клиента создан.
 *
 * <p>Публикуется через существующий outbox профиля ({@link com.bank.profile.outbox.OutboxRepository}),
 * в той же транзакции, что и создание профиля. Payload — обычная JSON-строка без типовых заголовков
 * {@code JsonSerializer} (их добавляет {@code JsonbSerializer}/{@code JacksonSerializer}, здесь
 * сериализация — вручную через {@code ObjectMapper.writeValueAsString}, как и {@code StaffAccessEvent}
 * в payment-api/account); ключ партиции — {@code userId}. Потребитель — authorization
 * ({@code ProfileCreatedListener}), читает топик через {@code StringDeserializer} и сам разбирает JSON.
 *
 * @param userId    id пользователя в authorization ({@code users.id}, он же {@code userId} из
 *                  {@code auth.user.registered})
 * @param profileId id созданного (или уже существующего — при повторе/гонке) профиля
 * @param createdAt время постановки события в outbox; потребитель его не использует, но оставлено
 *                  по формату §4.5
 */
public record ProfileCreatedEvent(Long userId, Long profileId, LocalDateTime createdAt) {
}