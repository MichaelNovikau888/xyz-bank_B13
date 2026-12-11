package com.bank.authorization.controller;

import com.bank.authorization.dto.LoginRequest;
import com.bank.authorization.dto.LoginResponse;
import com.bank.authorization.dto.UserInfo;
import com.bank.authorization.dto.UserRegistrationRequest;
import com.bank.authorization.dto.UserRegistrationResponse;
import com.bank.authorization.entity.User;
import com.bank.authorization.service.AuthService;
import com.bank.authorization.service.UserRegistrationService;
import com.bank.security.BankPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.security.PermitAll;
import jakarta.persistence.EntityExistsException;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP-вход сервиса authorization.
 *
 * <ul>
 *   <li>{@code POST /api/v1/auth/login} — вход по email и паролю (публичный);</li>
 *   <li>{@code POST /api/v1/auth/register} — самостоятельная регистрация клиента (публичный);</li>
 *   <li>{@code GET /api/v1/auth/me} — данные текущего пользователя (нужен токен).</li>
 * </ul>
 * Публичные пути заданы свойством {@code bank.security.public-paths}; аннотации доступа на методах
 * проверяет {@code ControllerSecurityCoverageTest}.
 */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "Authentication", description = "Login, registration and current user")
@RequiredArgsConstructor
@Slf4j
public class AuthController {

    private final UserRegistrationService registrationService;
    private final AuthService authService;

    @PostMapping("/login")
    @PermitAll
    @Operation(
            summary = "Login by email and password",
            description = "Returns a Bearer access token. Wrong email and wrong password give the same 401 "
                    + "INVALID_CREDENTIALS. 5 failed attempts per email in 15 minutes lead to 429.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Logged in"),
            @ApiResponse(responseCode = "400", description = "Validation error"),
            @ApiResponse(responseCode = "401", description = "INVALID_CREDENTIALS"),
            @ApiResponse(responseCode = "403", description = "ACCOUNT_BLOCKED"),
            @ApiResponse(responseCode = "409", description = "PROFILE_PENDING"),
            @ApiResponse(responseCode = "429", description = "TOO_MANY_ATTEMPTS")
    })
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.email(), request.password());
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Current user", description = "Data of the user the access token was issued to.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Current user"),
            @ApiResponse(responseCode = "401", description = "No or invalid token")
    })
    public UserInfo me(@AuthenticationPrincipal BankPrincipal principal) {
        return authService.currentUser(principal);
    }

    @PostMapping("/register")
    @PermitAll
    @Operation(
            summary = "Register new client",
            description = "Creates a new user account with role ROLE_USER and status PENDING_PROFILE "
                    + "(a role in the request body is ignored). "
                    + "Publishes UserRegistered event to auth.user.registered topic; profile-service creates "
                    + "the client profile and the account becomes ACTIVE shortly after (login gives 409 "
                    + "PROFILE_PENDING until then).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Registration accepted, profile is being created"),
            @ApiResponse(responseCode = "400", description = "Validation error (invalid email/password/phone)"),
            @ApiResponse(responseCode = "409", description = "Email already registered")
    })
    public ResponseEntity<UserRegistrationResponse> register(
            @Valid @RequestBody UserRegistrationRequest request) {

        try {
            User user = registrationService.registerUser(request);

            UserRegistrationResponse response = UserRegistrationResponse.builder()
                    .userId(user.getId())
                    .email(user.getEmail())
                    .message("Регистрация принята, профиль создаётся; войдите через несколько секунд.")
                    .build();

            return ResponseEntity.status(HttpStatus.CREATED).body(response);

        } catch (EntityExistsException e) {
            log.warn("Registration attempt with an already registered email");

            UserRegistrationResponse conflict = UserRegistrationResponse.builder()
                    .email(request.getEmail())
                    .message("Email is already registered. Please login.")
                    .build();

            return ResponseEntity.status(HttpStatus.CONFLICT).body(conflict);
        }
    }
}

