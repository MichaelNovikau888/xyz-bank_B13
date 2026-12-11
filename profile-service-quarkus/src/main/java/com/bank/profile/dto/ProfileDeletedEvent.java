package com.bank.profile.dto;

import java.time.LocalDateTime;

/**
 * Kafka-событие soft delete профиля.
 * Отправляется в топик audit.logs при вызове ProfileService.delete().
 * Позволяет history-service и другим сервисам реагировать на удаление.
 */
public class ProfileDeletedEvent {

    /** ID удалённого профиля */
    public Long profileId;

    /** Дата и время soft delete */
    public LocalDateTime deletedAt;

    /** Актор, выполнивший удаление (логин или "SYSTEM") */
    public String deletedBy;

    public ProfileDeletedEvent() {}

    public ProfileDeletedEvent(Long profileId, LocalDateTime deletedAt, String deletedBy) {
        this.profileId = profileId;
        this.deletedAt = deletedAt;
        this.deletedBy = deletedBy;
    }
}


