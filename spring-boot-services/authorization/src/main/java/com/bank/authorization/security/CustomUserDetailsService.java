package com.bank.authorization.security;

import com.bank.authorization.entity.User;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.service.UserRegistrationService.UserStatus;
import com.bank.security.Role;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Locale;

/**
 * Загрузка пользователя для входа по <b>email</b> (регистр не важен).
 *
 * <ul>
 *   <li>{@code enabled} только при статусе {@code ACTIVE} (и, для клиента, созданном профиле);</li>
 *   <li>{@code PENDING_PROFILE} → состояние {@link AccountState#PROFILE_PENDING} (409 PROFILE_PENDING);</li>
 *   <li>{@code BLOCKED} → {@link AccountState#BLOCKED} (403 ACCOUNT_BLOCKED).</li>
 * </ul>
 * HTTP-коды выставляет {@code AuthService} после проверки пароля, а не этот класс.
 */
@Slf4j
@RequiredArgsConstructor
@Service
public class CustomUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    /** Единый вид email для поиска и хранения. */
    public static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        final User user = userRepository.findByEmail(normalizeEmail(email))
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        Role role = parseRole(user);
        return new BankUserDetails(
                user.getId(),
                user.getProfileId(),
                user.getEmail(),
                user.getPassword(),
                role,
                stateOf(user, role));
    }

    private static Role parseRole(User user) {
        try {
            return Role.fromAuthority(user.getRole());
        } catch (IllegalArgumentException e) {
            log.warn("User id={} has an unknown role in the database", user.getId());
            return null;
        }
    }

    private static AccountState stateOf(User user, Role role) {
        final UserStatus status = parseStatus(user.getStatus());
        if (status == null || role == null) {
            return AccountState.DISABLED;
        }
        return switch (status) {
            case BLOCKED -> AccountState.BLOCKED;
            case PENDING_PROFILE, PENDING_VERIFICATION -> AccountState.PROFILE_PENDING;
            case ACTIVE -> role == Role.USER && user.getProfileId() == null
                    ? AccountState.PROFILE_PENDING
                    : AccountState.ACTIVE;
        };
    }

    private static UserStatus parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return UserStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}


