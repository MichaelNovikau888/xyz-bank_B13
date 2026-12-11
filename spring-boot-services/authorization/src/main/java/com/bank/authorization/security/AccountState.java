package com.bank.authorization.security;

/** Что учётная запись позволяет сделать при входе. */
public enum AccountState {
    /** Вход разрешён. */
    ACTIVE,
    /** Профиль клиента ещё не создан / не подтверждён → 409 PROFILE_PENDING. */
    PROFILE_PENDING,
    /** Учётная запись заблокирована → 403 ACCOUNT_BLOCKED. */
    BLOCKED,
    /** Неизвестный статус или роль: вход закрыт, причина наружу не раскрывается. */
    DISABLED
}


