package com.bank.authorization.dto;

import java.util.List;

/**
 * Сведения о пользователе в ответах входа и {@code /me}.
 *
 * @param id        {@code users.id}
 * @param profileId id профиля клиента; {@code null} у персонала
 * @param roles     authority вида {@code ROLE_USER} (как в claim {@code authorities} токена)
 */
public record UserInfo(Long id, Long profileId, String email, List<String> roles) {
}


