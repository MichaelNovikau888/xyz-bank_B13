package com.bank.authorization.service;

import com.bank.authorization.dto.LoginResponse;
import com.bank.authorization.dto.UserInfo;
import com.bank.authorization.entity.User;
import com.bank.authorization.exception.AuthApiException;
import com.bank.authorization.metrics.AuthMetrics;
import com.bank.authorization.repository.UserRepository;
import com.bank.authorization.security.BankUserDetails;
import com.bank.authorization.security.CustomUserDetailsService;
import com.bank.authorization.security.LoginRateLimiter;
import com.bank.authorization.utils.JwtTokenUtil;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.UnauthorizedException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Вход по email и паролю и выпуск access-токена.
 *
 * <p>Порядок решений (design.md, B3):
 * <ol>
 *   <li>лимит неудачных попыток на email исчерпан → 429;</li>
 *   <li>нет пользователя ИЛИ неверный пароль → 401 {@code INVALID_CREDENTIALS} (один и тот же код);</li>
 *   <li>пароль верен, но статус не {@code ACTIVE} → 409 {@code PROFILE_PENDING} / 403 {@code ACCOUNT_BLOCKED}
 *       (статус сообщается только тому, кто знает пароль);</li>
 *   <li>иначе — токен.</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final CustomUserDetailsService userDetailsService;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenUtil jwtTokenUtil;
    private final LoginRateLimiter rateLimiter;
    private final AuthMetrics authMetrics;
    private final UserRepository userRepository;

    public LoginResponse login(String rawEmail, String password) {
        final String email = CustomUserDetailsService.normalizeEmail(rawEmail);

        if (rateLimiter.isBlocked(email)) {
            log.warn("Login rejected: too many failed attempts");
            throw AuthApiException.tooManyAttempts();
        }

        final BankUserDetails user;
        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, password));
            user = (BankUserDetails) authentication.getPrincipal();
        } catch (BadCredentialsException e) {
            throw failedAttempt(email);
        } catch (AccountStatusException e) {
            // Spring проверяет статус ДО пароля, поэтому пароль перепроверяем сами, прежде чем назвать причину.
            throw statusFailure(email, password);
        }

        rateLimiter.reset(email);
        authMetrics.getLoginSuccess().increment();

        String token = jwtTokenUtil.generateToken(user.getUserId(), user.getProfileId(), List.of(user.getRole()));
        return new LoginResponse(token, LoginResponse.BEARER, jwtTokenUtil.expiresInSeconds(),
                new UserInfo(user.getUserId(), user.getProfileId(), user.getEmail(),
                        List.of(user.getRole().authority())));
    }

    /** Данные текущего пользователя по токену; токен не от этого сервиса или пользователя уже нет → 401. */
    public UserInfo currentUser(BankPrincipal principal) {
        final long userId;
        try {
            userId = Long.parseLong(principal.userId());
        } catch (NumberFormatException e) {
            throw new UnauthorizedException("Unknown subject");
        }
        final User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Unknown subject"));

        List<String> roles = principal.roles().stream().map(Role::authority).sorted().toList();
        return new UserInfo(user.getId(), principal.profileId(), user.getEmail(), roles);
    }

    private AuthApiException failedAttempt(String email) {
        rateLimiter.recordFailure(email);
        authMetrics.getLoginFailed().increment();
        return AuthApiException.invalidCredentials();
    }

    private AuthApiException statusFailure(String email, String password) {
        final BankUserDetails user;
        try {
            user = (BankUserDetails) userDetailsService.loadUserByUsername(email);
        } catch (RuntimeException e) {
            return failedAttempt(email);
        }
        if (!passwordEncoder.matches(password, user.getPassword())) {
            return failedAttempt(email);
        }
        return switch (user.getState()) {
            case PROFILE_PENDING -> AuthApiException.profilePending();
            case BLOCKED -> AuthApiException.accountBlocked();
            // ACTIVE сюда не попадает; DISABLED (неизвестный статус/роль) — наружу как обычный отказ
            default -> failedAttempt(email);
        };
    }
}


