package com.bank.security;

/**
 * Роли банка (SPEC §2). В токене хранятся как authority с префиксом {@code ROLE_}.
 * Владелец банка = {@link #ADMIN} (решение D1).
 */
public enum Role {
    /** Клиент. */
    USER,
    /** Операционист (кассир). */
    OPERATOR,
    /** Администрация / владелец банка. */
    ADMIN;

    private static final String PREFIX = "ROLE_";

    /** Строка для claim {@code authorities}, например {@code "ROLE_USER"}. */
    public String authority() {
        return PREFIX + name();
    }

    /** Персонал банка: оператор или администратор. */
    public boolean isStaff() {
        return this == OPERATOR || this == ADMIN;
    }

    /**
     * Разбор authority из токена.
     *
     * @throws IllegalArgumentException если значение пустое или неизвестно
     *                                  (значение в сообщение не попадает — оно приходит из токена)
     */
    public static Role fromAuthority(String authority) {
        if (authority != null) {
            for (Role role : values()) {
                if (role.authority().equals(authority)) {
                    return role;
                }
            }
        }
        throw new IllegalArgumentException("Unknown authority");
    }
}

