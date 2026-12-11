package com.bank.account.controller;

import com.bank.account.dto.CreateCreditCardRequest;
import com.bank.account.dto.CreditCardDto;
import com.bank.account.dto.UpdateCardLimitRequest;
import com.bank.account.service.CreditCardService;
import com.bank.account.service.CreditCardService.Owned;
import com.bank.security.BankPrincipal;
import com.bank.security.spring.BankAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST controller for credit card operations (SPEC §2, блок B8; паттерн — B6/B7).
 *
 * <p>Роль задаёт {@code @PreAuthorize} на каждом методе; владение (карта/счёт принадлежит клиенту из токена)
 * проверяет {@code CardAccessGuard} в сервисе. Аудит чтения персоналом — здесь, вне транзакции сервиса.
 *
 * <p>Base URL: /api/account/api/cards  (с учётом context-path /api/account). Карты клиента по
 * {@code profileId} — в {@link ClientCardsController}.
 */
@RestController
@RequestMapping("/api/cards")
@Tag(name = "Credit Card", description = "Credit card management API (role-based access)")
@RequiredArgsConstructor
@Slf4j
public class CreditCardController {

    private final CreditCardService creditCardService;
    private final BankAccess        bankAccess;

    @Operation(summary = "Create new credit card",
            description = "USER — only for own account (403 otherwise), ADMIN — any account.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Card created"),
            @ApiResponse(responseCode = "400", description = "Invalid input"),
            @ApiResponse(responseCode = "403", description = "Not your account / role not allowed"),
            @ApiResponse(responseCode = "404", description = "Account not found (ADMIN)")
    })
    @PostMapping
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<CreditCardDto> createCard(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Valid @RequestBody CreateCreditCardRequest request) {
        log.info("REST: Create credit card for account: {}", request.getAccountId());
        return ResponseEntity.status(HttpStatus.CREATED).body(creditCardService.create(principal, request));
    }

    @Operation(summary = "Get credit card by ID",
            description = "USER — card of own account (404 otherwise), OPERATOR/ADMIN — any (access is audited).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Card found"),
            @ApiResponse(responseCode = "404", description = "Card not found")
    })
    @GetMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<CreditCardDto> getCardById(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Card ID") @PathVariable Long id) {
        log.info("REST: Get credit card by ID: {}", id);
        Owned<CreditCardDto> card = creditCardService.getById(principal, id);
        // владелец известен только после загрузки → аудит вручную (fail-closed: нет записи — нет ответа)
        bankAccess.auditIfStaff(card.ownerProfileId());
        return ResponseEntity.ok(card.value());
    }

    @Operation(summary = "Get all cards for an account",
            description = "USER — only if the account is own (403 otherwise), OPERATOR/ADMIN — any (access is audited).")
    @GetMapping("/account/{accountId}")
    @PreAuthorize("isAuthenticated()")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<List<CreditCardDto>> getCardsByAccount(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Account ID") @PathVariable Long accountId) {
        log.info("REST: Get cards for account: {}", accountId);
        Owned<List<CreditCardDto>> cards = creditCardService.getByAccountId(principal, accountId);
        bankAccess.auditIfStaff(cards.ownerProfileId());
        return ResponseEntity.ok(cards.value());
    }

    @Operation(summary = "Block credit card",
            description = "USER — own card, OPERATOR/ADMIN — any.")
    @PatchMapping("/{id}/block")
    @PreAuthorize("hasAnyRole('USER','OPERATOR','ADMIN')")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<CreditCardDto> blockCard(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Card ID") @PathVariable Long id) {
        log.info("REST: Block credit card: {}", id);
        return ResponseEntity.ok(creditCardService.block(principal, id));
    }

    @Operation(summary = "Unblock credit card", description = "OPERATOR/ADMIN only.")
    @PatchMapping("/{id}/unblock")
    @PreAuthorize("hasAnyRole('OPERATOR','ADMIN')")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<CreditCardDto> unblockCard(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Card ID") @PathVariable Long id) {
        log.info("REST: Unblock credit card: {}", id);
        return ResponseEntity.ok(creditCardService.unblock(principal, id));
    }

    @Operation(summary = "Update card limits", description = "USER — own card, ADMIN — any.")
    @PutMapping("/{id}/limit")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<CreditCardDto> updateLimit(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Card ID") @PathVariable Long id,
            @Valid @RequestBody UpdateCardLimitRequest request) {
        log.info("REST: Update limits for card: {}", id);
        return ResponseEntity.ok(creditCardService.updateLimit(principal, id, request));
    }

    @Operation(summary = "Delete credit card", description = "ADMIN only.")
    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<Void> deleteCard(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Parameter(description = "Card ID") @PathVariable Long id) {
        log.info("REST: Delete credit card: {}", id);
        creditCardService.delete(principal, id);
        return ResponseEntity.noContent().build();
    }
}
