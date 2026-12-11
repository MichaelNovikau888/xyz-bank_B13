package com.bank.security;

import java.util.Objects;
import java.util.Set;

/**
 * Аутентифицированный субъект, восстановленный из токена.
 *
 * @param userId    {@code users.id} (claim {@code sub})
 * @param profileId id профиля клиента (claim {@code profileId}); {@code null} у персонала
 * @param roles     роли из claim {@code authorities}
 */
public record BankPrincipal(String userId, Long profileId, Set<Role> roles) {

    public BankPrincipal {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        Objects.requireNonNull(roles, "roles");
        roles = Set.copyOf(roles);
    }

    public boolean hasRole(Role role) {
        return roles.contains(role);
    }

    /** Оператор или администратор. */
    public boolean isStaff() {
        return roles.stream().anyMatch(Role::isStaff);
    }
}

