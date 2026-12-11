package com.bank.security;

/**
 * Приёмник аудита доступа персонала (SPEC §4.4). Вызывается только для staff при чтении чужих данных.
 * Реализация по умолчанию — {@link LoggingStaffAccessAuditor}; сервисы добавляют запись в outbox
 * (топик {@code staff.access}, ключ партиции = {@code targetProfileId}).
 */
public interface StaffAccessAuditor {

    void record(BankPrincipal actor, String action, String resource, Long targetProfileId);
}

