package com.bank.authorization.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Событие {@code profile.created}: profile-service создал профиль клиента.
 * Payload (SPEC §4.5): {@code {userId, profileId, createdAt}}; {@code createdAt} здесь не нужен,
 * поэтому не объявлен — лишние поля игнорируются.
 *
 * @param userId    id пользователя в authorization ({@code users.id}, он же {@code userId} из
 *                  {@code auth.user.registered})
 * @param profileId id созданного профиля (станет {@code users.profile_id})
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProfileCreatedEvent(Long userId, Long profileId) {
}

