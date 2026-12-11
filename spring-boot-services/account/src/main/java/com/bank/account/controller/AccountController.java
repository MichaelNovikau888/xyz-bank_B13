package com.bank.account.controller;

import com.bank.account.dto.AccountDto;
import com.bank.account.dto.AccountPage;
import com.bank.account.dto.CreateAccountRequest;
import com.bank.account.service.AccountService;
import com.bank.security.BankPrincipal;
import com.bank.security.spring.BankAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST-контроллер счетов (SPEC §2, §4, блок B7; паттерн — {@code PaymentController} из B6).
 *
 * <p>Токен проверяет {@code BearerJwtAuthenticationFilter} из {@code bank-security-spring} (нет/невалиден → 401
 * до контроллера); права задаются аннотациями на каждом методе — метод без {@code @PreAuthorize} ловит
 * {@code ControllerSecurityCoverageTest}. Контроллер тонкий: роль → какой метод сервиса вызвать → аудит.
 *
 * <p>URL с {@code context-path}: {@code /api/account/api/v1/...}.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Accounts", description = "Client accounts API (role-based access)")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final BankAccess     bankAccess;

    // ── GET /api/v1/clients/{profileId}/accounts ──────────────────────────────

    /**
     * Счета клиента: сам клиент или персонал. Для персонала аудит пишет {@code BankAccess} автоматически
     * (внутри {@code selfOrStaff}), вручную здесь ничего не вызывается.
     */
    @GetMapping("/clients/{profileId}/accounts")
    @PreAuthorize("@bankAccess.selfOrStaff(#profileId)")
    @Operation(
            summary = "Get accounts of a client",
            description = "Own accounts for USER, any client for OPERATOR/ADMIN (access is audited)."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<List<AccountDto>> getClientAccounts(@PathVariable long profileId) {
        return ResponseEntity.ok(accountService.getAccountsByProfileId(profileId));
    }

    // ── GET /api/v1/accounts/{id} ─────────────────────────────────────────────

    /**
     * Счёт по id. USER видит только свой (чужой или несуществующий — одинаково 404, существование не
     * раскрываем); персонал — любой, и это чтение чужих данных аудируется (SPEC §4.4) до ответа.
     */
    @GetMapping("/accounts/{id}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get account by ID")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<AccountDto> getAccountById(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @PathVariable Long id) {

        if (principal.isStaff()) {
            AccountDto account = accountService.getAccountById(id);
            // владелец известен только после загрузки → аудит вручную (fail-closed: нет записи — нет ответа)
            bankAccess.auditIfStaff(account.getProfileId());
            return ResponseEntity.ok(account);
        }
        // клиент: счёт ищется сразу в его скоупе; без profileId в токене найти нечего → тот же 404
        return ResponseEntity.ok(accountService.getAccountByIdForProfile(id, principal.profileId()));
    }

    // ── GET /api/v1/accounts?page&size ────────────────────────────────────────

    /**
     * Все счета всех клиентов, постранично. Только персонал (OPERATOR, ADMIN). Аудита нет: у общего списка
     * нет {@code targetProfileId} (SPEC §4.4 требует аудит при чтении по {@code profileId} или по id объекта).
     */
    @GetMapping("/accounts")
    @PreAuthorize("hasAnyRole('OPERATOR','ADMIN')")
    @Operation(
            summary = "Get all accounts (staff)",
            description = "Returns all accounts paginated, sorted by id. page >= 0, 1 <= size <= 100."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<AccountPage> getAllAccounts(
            @Parameter(description = "Номер страницы (0-based)")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы (1–100)")
            @RequestParam(defaultValue = "20") int size) {

        return ResponseEntity.ok(accountService.getAccountsPage(page, size));
    }

    // ── POST /api/v1/clients/{profileId}/accounts ─────────────────────────────

    /**
     * Открытие счёта клиенту. Только ADMIN. {@code profileId} берётся из пути; {@code id} выдаёт БД
     * (в теле его нет — см. {@link CreateAccountRequest}). Статус ответа 200 (SPEC B7, «Приёмка»).
     */
    @PostMapping("/clients/{profileId}/accounts")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            summary = "Open account for a client (admin)",
            description = "Creates a new account for the client from the path. profileId/id in the body are ignored."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<AccountDto> createAccount(
            @PathVariable long profileId,
            @Valid @RequestBody CreateAccountRequest request) {

        AccountDto dto = AccountDto.builder()
                .id(null)
                .profileId(profileId)
                .accountNumber(request.getAccountNumber())
                .passportId(request.getPassportId())
                .bankDetailsId(request.getBankDetailsId())
                .money(request.getMoney())
                .build();
        return ResponseEntity.ok(accountService.createNewAccount(dto));
    }
}

