package com.bank.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AccessPolicyTest {

    private static final long OWN = 10L;
    private static final long OTHER = 11L;

    private final BankPrincipal user = new BankPrincipal("u-1", OWN, Set.of(Role.USER));
    private final BankPrincipal userNoProfile = new BankPrincipal("u-2", null, Set.of(Role.USER));
    private final BankPrincipal operator = new BankPrincipal("o-1", null, Set.of(Role.OPERATOR));
    private final BankPrincipal admin = new BankPrincipal("a-1", null, Set.of(Role.ADMIN));

    // ── requireSelfOrStaff: 3 роли × свой / чужой / без profileId ───────────

    @Test
    @DisplayName("USER: свой profileId → SELF")
    void userOwn() {
        assertThat(AccessPolicy.requireSelfOrStaff(user, OWN)).isEqualTo(AccessKind.SELF);
    }

    @Test
    @DisplayName("USER: чужой profileId → AccessDenied")
    void userOther() {
        assertThatThrownBy(() -> AccessPolicy.requireSelfOrStaff(user, OTHER))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("USER без profileId → AccessDenied на любой id")
    void userWithoutProfile() {
        assertThatThrownBy(() -> AccessPolicy.requireSelfOrStaff(userNoProfile, OWN))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AccessPolicy.requireSelfOrStaff(userNoProfile, 0L))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("OPERATOR: свой / чужой / без profileId → STAFF")
    void operatorAlwaysStaff() {
        assertThat(AccessPolicy.requireSelfOrStaff(operator, OWN)).isEqualTo(AccessKind.STAFF);
        assertThat(AccessPolicy.requireSelfOrStaff(operator, OTHER)).isEqualTo(AccessKind.STAFF);
        BankPrincipal operatorWithProfile = new BankPrincipal("o-2", OWN, Set.of(Role.OPERATOR));
        assertThat(AccessPolicy.requireSelfOrStaff(operatorWithProfile, OWN)).isEqualTo(AccessKind.STAFF);
    }

    @Test
    @DisplayName("ADMIN: свой / чужой / без profileId → STAFF")
    void adminAlwaysStaff() {
        assertThat(AccessPolicy.requireSelfOrStaff(admin, OWN)).isEqualTo(AccessKind.STAFF);
        assertThat(AccessPolicy.requireSelfOrStaff(admin, OTHER)).isEqualTo(AccessKind.STAFF);
        BankPrincipal adminWithProfile = new BankPrincipal("a-2", OWN, Set.of(Role.ADMIN));
        assertThat(AccessPolicy.requireSelfOrStaff(adminWithProfile, OWN)).isEqualTo(AccessKind.STAFF);
    }

    @Test
    @DisplayName("USER+OPERATOR на своём profileId → STAFF (персонал аудируется всегда)")
    void staffWinsOverUser() {
        BankPrincipal both = new BankPrincipal("x", OWN, Set.of(Role.USER, Role.OPERATOR));

        assertThat(AccessPolicy.requireSelfOrStaff(both, OWN)).isEqualTo(AccessKind.STAFF);
    }

    @Test
    @DisplayName("принципала нет → Unauthorized, а не Denied")
    void nullPrincipal() {
        assertThatThrownBy(() -> AccessPolicy.requireSelfOrStaff(null, OWN))
                .isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> AccessPolicy.requireStaff(null)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> AccessPolicy.requireAdmin(null)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> AccessPolicy.requireRole(null, Role.USER))
                .isInstanceOf(UnauthorizedException.class);
    }

    // ── requireRole / requireStaff / requireAdmin ───────────────────────────

    @Test
    @DisplayName("requireStaff: OPERATOR и ADMIN проходят, USER — нет")
    void requireStaff() {
        AccessPolicy.requireStaff(operator);
        AccessPolicy.requireStaff(admin);
        assertThatThrownBy(() -> AccessPolicy.requireStaff(user)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("requireAdmin: только ADMIN")
    void requireAdmin() {
        AccessPolicy.requireAdmin(admin);
        assertThatThrownBy(() -> AccessPolicy.requireAdmin(operator)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> AccessPolicy.requireAdmin(user)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("requireRole: достаточно одной из перечисленных")
    void requireRoleAnyOf() {
        AccessPolicy.requireRole(operator, Role.OPERATOR, Role.ADMIN);
        AccessPolicy.requireRole(user, Role.USER);
        assertThatThrownBy(() -> AccessPolicy.requireRole(user, Role.OPERATOR, Role.ADMIN))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("requireRole без ролей — ошибка программиста, а не «доступ разрешён»")
    void requireRoleWithoutRoles() {
        assertThatThrownBy(() -> AccessPolicy.requireRole(admin)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("сообщения исключений не содержат данных субъекта")
    void messagesAreGeneric() {
        assertThatThrownBy(() -> AccessPolicy.requireSelfOrStaff(user, OTHER))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("u-1").doesNotContain("11"));
    }

    // ── BankPrincipal ────────────────────────────────────────────────────────

    @Test
    @DisplayName("BankPrincipal: isStaff / hasRole, роли неизменяемы, userId обязателен")
    void principalBasics() {
        assertThat(user.isStaff()).isFalse();
        assertThat(operator.isStaff()).isTrue();
        assertThat(admin.isStaff()).isTrue();
        assertThat(admin.hasRole(Role.ADMIN)).isTrue();
        assertThat(admin.hasRole(Role.OPERATOR)).isFalse();
        assertThatThrownBy(() -> user.roles().add(Role.ADMIN)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> new BankPrincipal(" ", null, Set.of(Role.ADMIN)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

