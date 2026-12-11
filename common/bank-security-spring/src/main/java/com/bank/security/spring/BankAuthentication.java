package com.bank.security.spring;

import com.bank.security.BankPrincipal;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Аутентификация, восстановленная из токена: principal = {@link BankPrincipal},
 * authorities = роли из токена с префиксом {@code ROLE_} (поэтому {@code hasRole('ADMIN')} работает как есть).
 * Всегда {@code authenticated = true}: создаётся только после успешной проверки подписи.
 */
@SuppressWarnings("serial")
public final class BankAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;

    private final BankPrincipal principal;

    public BankAuthentication(BankPrincipal principal) {
        super(authoritiesOf(Objects.requireNonNull(principal, "principal")));
        this.principal = principal;
        super.setAuthenticated(true);
    }

    private static List<GrantedAuthority> authoritiesOf(BankPrincipal principal) {
        List<String> names = new ArrayList<>();
        principal.roles().forEach(role -> names.add(role.authority()));
        names.sort(String::compareTo); // порядок стабилен — удобно в тестах и логах
        List<GrantedAuthority> authorities = new ArrayList<>(names.size());
        for (String name : names) {
            authorities.add(new SimpleGrantedAuthority(name));
        }
        return authorities;
    }

    @Override
    public Object getCredentials() {
        return null; // токен после проверки не хранится
    }

    @Override
    public BankPrincipal getPrincipal() {
        return principal;
    }

    /** {@code users.id} — токен и роли в имя не попадают. */
    @Override
    public String getName() {
        return principal.userId();
    }
}

