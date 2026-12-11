package com.bank.account.controller;

import com.bank.account.dto.CreditCardDto;
import com.bank.account.service.CreditCardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Карты клиента по {@code profileId} (SPEC §4.1, блок B8) — тот же вид URL, что у счетов
 * ({@code /api/v1/clients/{profileId}/accounts}) и платежей. Отдельный контроллер: у
 * {@link CreditCardController} общий префикс {@code /api/cards}.
 *
 * <p>URL с {@code context-path}: {@code /api/account/api/v1/clients/{profileId}/cards}.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Client cards", description = "Cards of a client (role-based access)")
@RequiredArgsConstructor
public class ClientCardsController {

    private final CreditCardService creditCardService;

    /** Своё — USER, любого клиента — персонал. Аудит staff пишет {@code BankAccess} внутри {@code selfOrStaff}. */
    @GetMapping("/clients/{profileId}/cards")
    @PreAuthorize("@bankAccess.selfOrStaff(#profileId)")
    @Operation(
            summary = "Get cards of a client",
            description = "Own cards for USER, any client for OPERATOR/ADMIN (access is audited)."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<List<CreditCardDto>> getClientCards(@PathVariable long profileId) {
        return ResponseEntity.ok(creditCardService.getByProfileId(profileId));
    }
}
