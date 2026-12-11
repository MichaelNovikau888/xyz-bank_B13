package com.bank.payment.controller;

import com.bank.payment.dto.CreatePaymentRequest;
import com.bank.payment.dto.PagedResponse;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.service.IdempotencyKeyGenerator;
import com.bank.payment.service.PaymentQueryService;
import com.bank.payment.service.PaymentService;
import com.bank.security.AccessDeniedException;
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

/**
 * REST-контроллер платежей (SPEC §2, §4, блок B6 — эталонный сервис).
 *
 * <p>Безопасность: токен проверяет {@code BearerJwtAuthenticationFilter} из {@code bank-security-spring}
 * (нет/невалиден → 401 до контроллера), права задаются аннотациями на каждом методе — метод без
 * {@code @PreAuthorize} ловит {@code ControllerSecurityCoverageTest}. {@code clientId} платежа — всегда
 * {@code profileId} из токена, а не из тела запроса, так что подменить клиента нельзя.
 *
 * <p>{@code clientId} в БД остаётся строкой: {@code String.valueOf(profileId)}.
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Payments", description = "Payment creation and status API")
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentService          paymentService;
    private final PaymentQueryService     paymentQueryService;
    private final IdempotencyKeyGenerator keyGenerator;
    private final BankAccess              bankAccess;

    // ── POST /api/v1/payments ──────────────────────────────────────────────────

    /**
     * Создание платежа с поддержкой идемпотентности. Только клиент (USER), от своего имени.
     * Idempotency-Key генерируется сервером: clientId + amount + recipient + 3s window.
     */
    @PostMapping("/payments")
    @PreAuthorize("hasRole('USER')")
    @Operation(
        summary = "Create payment",
        description = "Creates a new payment on behalf of the authenticated client (profileId from JWT). " +
                      "Idempotency-Key is generated server-side from clientId + amount + recipient + 3s window."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<PaymentResponse> createPayment(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @Valid @RequestBody CreatePaymentRequest request) {

        String clientId = clientIdOf(principal);

        String idempotencyKey = keyGenerator.generateKey(
                clientId,
                request.getRecipientAccount(),
                request.getAmount(),
                request.getCurrency()
        );

        return ResponseEntity.ok(paymentService.createPayment(clientId, idempotencyKey, request));
    }

    // ── GET /api/v1/payments ───────────────────────────────────────────────────

    /**
     * Все платежи всех клиентов, постранично. Только персонал (OPERATOR, ADMIN).
     */
    @GetMapping("/payments")
    @PreAuthorize("hasAnyRole('OPERATOR','ADMIN')")
    @Operation(
            summary = "Get all payments (staff)",
            description = "Returns all payments paginated. Sorted by createdAt descending."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<PagedResponse<PaymentResponse>> getAllPayments(
            @Parameter(description = "Номер страницы (0-based)")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы (1–200)")
            @RequestParam(defaultValue = "20") int size) {

        return ResponseEntity.ok(paymentQueryService.getAllPayments(page, size));
    }

    // ── GET /api/v1/payments/{paymentId} ──────────────────────────────────────

    /**
     * Платёж по id. USER видит только свой (чужой или несуществующий — одинаково 404, существование не
     * раскрываем); персонал — любой, и это чтение чужих данных аудируется (SPEC §4.4) до ответа.
     */
    @GetMapping("/payments/{paymentId}")
    @PreAuthorize("isAuthenticated()")
    @Operation(summary = "Get payment status by ID")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<PaymentResponse> getPaymentStatus(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @PathVariable Long paymentId) {

        if (principal.isStaff()) {
            PaymentResponse response = paymentQueryService.getPayment(paymentId);
            // владелец известен только после загрузки → аудит вручную (fail-closed: нет записи — нет ответа)
            bankAccess.auditIfStaff(profileIdOrNull(response.getClientId()));
            return ResponseEntity.ok(response);
        }
        return ResponseEntity.ok(paymentService.getPaymentStatus(clientIdOf(principal), paymentId));
    }

    // ── GET /api/v1/payments/by-key/{key} ─────────────────────────────────────

    /**
     * Свой платёж по идемпотентному ключу. Только клиент (USER).
     */
    @GetMapping("/payments/by-key/{key}")
    @PreAuthorize("hasRole('USER')")
    @Operation(summary = "Get own payment by idempotency key")
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<PaymentResponse> getPaymentByKey(
            @Parameter(hidden = true) @AuthenticationPrincipal BankPrincipal principal,
            @PathVariable("key") String key) {

        return ResponseEntity.ok(paymentService.getPaymentByKey(clientIdOf(principal), key));
    }

    // ── GET /api/v1/clients/{profileId}/payments ──────────────────────────────

    /**
     * Платежи клиента: сам клиент или персонал. Для персонала аудит пишет {@code BankAccess} автоматически.
     */
    @GetMapping("/clients/{profileId}/payments")
    @PreAuthorize("@bankAccess.selfOrStaff(#profileId)")
    @Operation(
            summary = "Get payments of a client",
            description = "Own payments for USER, any client for OPERATOR/ADMIN (access is audited). " +
                          "Sorted by createdAt descending; optional filter by status."
    )
    @SecurityRequirement(name = "BearerAuth")
    public ResponseEntity<PagedResponse<PaymentResponse>> getClientPayments(
            @PathVariable long profileId,
            @Parameter(description = "Фильтр по статусу платежа")
            @RequestParam(required = false) PaymentStatus status,
            @Parameter(description = "Номер страницы (0-based)")
            @RequestParam(defaultValue = "0") int page,
            @Parameter(description = "Размер страницы (1–200)")
            @RequestParam(defaultValue = "20") int size) {

        return ResponseEntity.ok(paymentQueryService.getPaymentsOfClient(profileId, status, page, size));
    }

    // ── Private ───────────────────────────────────────────────────────────────

    /** clientId для БД. У USER {@code profileId} гарантирует JwtVerifier; null — защитная проверка → 403. */
    private static String clientIdOf(BankPrincipal principal) {
        if (principal.profileId() == null) {
            throw new AccessDeniedException("Client profile is required");
        }
        return String.valueOf(principal.profileId());
    }

    /** Старые строки могли получить нечисловой clientId; аудиту тогда достаётся null, а не 500. */
    private static Long profileIdOrNull(String clientId) {
        try {
            return Long.valueOf(clientId);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

