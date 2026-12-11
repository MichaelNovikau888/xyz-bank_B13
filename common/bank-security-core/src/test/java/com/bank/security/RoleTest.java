package com.bank.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RoleTest {

    @Test
    @DisplayName("authority() и fromAuthority() взаимно обратны")
    void roundTrip() {
        assertThat(Role.USER.authority()).isEqualTo("ROLE_USER");
        assertThat(Role.OPERATOR.authority()).isEqualTo("ROLE_OPERATOR");
        assertThat(Role.ADMIN.authority()).isEqualTo("ROLE_ADMIN");
        for (Role role : Role.values()) {
            assertThat(Role.fromAuthority(role.authority())).isEqualTo(role);
        }
    }

    @Test
    @DisplayName("неизвестное / пустое / без префикса / в другом регистре → IllegalArgumentException")
    void unknown() {
        for (String bad : new String[]{null, "", "USER", "role_user", "ROLE_SUPERUSER"}) {
            assertThatThrownBy(() -> Role.fromAuthority(bad)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @DisplayName("staff = OPERATOR и ADMIN")
    void staff() {
        assertThat(Role.USER.isStaff()).isFalse();
        assertThat(Role.OPERATOR.isStaff()).isTrue();
        assertThat(Role.ADMIN.isStaff()).isTrue();
    }
}

