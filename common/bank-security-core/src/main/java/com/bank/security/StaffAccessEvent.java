package com.bank.security;

import java.time.Instant;
import java.util.Objects;

/**
 * Факт чтения персоналом данных клиента (SPEC §4.4).
 *
 * @param actorUserId     {@code users.id} сотрудника
 * @param actorRole       роль сотрудника ({@link Role#ADMIN}, если есть обе)
 * @param action          HTTP-метод + шаблон пути, например {@code GET /api/v1/clients/{profileId}/payments}
 * @param resource        фактический URI
 * @param targetProfileId чьи данные прочитаны
 * @param at              момент доступа
 */
public record StaffAccessEvent(String actorUserId, Role actorRole, String action, String resource,
                               Long targetProfileId, Instant at) {

    public StaffAccessEvent {
        Objects.requireNonNull(actorUserId, "actorUserId");
        Objects.requireNonNull(actorRole, "actorRole");
        Objects.requireNonNull(at, "at");
    }

    public static StaffAccessEvent of(BankPrincipal actor, String action, String resource,
                                      Long targetProfileId, Instant at) {
        Role role = actor.hasRole(Role.ADMIN) ? Role.ADMIN : Role.OPERATOR;
        return new StaffAccessEvent(actor.userId(), role, action, resource, targetProfileId, at);
    }
}

