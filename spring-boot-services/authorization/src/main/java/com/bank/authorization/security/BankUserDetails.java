package com.bank.authorization.security;

import com.bank.security.Role;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.List;

/**
 * Данные пользователя для входа. {@code enabled} только при {@link AccountState#ACTIVE};
 * заблокированный — {@code accountNonLocked = false}.
 *
 * <p>Статус сообщается клиенту только ПОСЛЕ проверки пароля (см. {@code AuthService}), иначе по ответу
 * можно было бы выяснять, какие email зарегистрированы.
 */
public final class BankUserDetails implements UserDetails {

    private static final long serialVersionUID = 1L;

    private final long userId;
    private final Long profileId;
    private final String email;
    private final String password;
    private final Role role;
    private final AccountState state;

    public BankUserDetails(long userId, Long profileId, String email, String password, Role role, AccountState state) {
        this.userId = userId;
        this.profileId = profileId;
        this.email = email;
        this.password = password;
        this.role = role;
        this.state = state;
    }

    public long getUserId() {
        return userId;
    }

    public Long getProfileId() {
        return profileId;
    }

    public String getEmail() {
        return email;
    }

    /** Роль ядра; {@code null}, если в БД неизвестное значение (тогда состояние — DISABLED). */
    public Role getRole() {
        return role;
    }

    public AccountState getState() {
        return state;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return role == null ? List.of() : List.of(new SimpleGrantedAuthority(role.authority()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return state != AccountState.BLOCKED;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return state == AccountState.ACTIVE;
    }

    /** Пароль и email в строковое представление не попадают. */
    @Override
    public String toString() {
        return "BankUserDetails[userId=" + userId + ", state=" + state + "]";
    }
}


