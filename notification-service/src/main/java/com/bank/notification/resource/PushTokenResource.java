package com.bank.notification.resource;

import com.bank.notification.dto.ErrorResponse;
import com.bank.notification.dto.RegisterPushTokenRequest;
import com.bank.notification.dto.RegisterPushTokenResponse;
import com.bank.notification.service.PushNotificationService;
import com.bank.security.AccessDeniedException;
import com.bank.security.AccessPolicy;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.quarkus.CurrentPrincipal;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * REST API для регистрации push-токенов мобильных устройств.
 *
 * <p>POST /api/v1/push/register — вызывается из мобильного приложения при первом запуске
 * или при обновлении FCM-токена. Токен сохраняется в Redis: push:token:{clientId}, TTL=30 дней.
 *
 * <p>Доступ (SPEC §2, B12): USER регистрирует токен только на свой {@code clientId} ({@code profileId} из токена),
 * ADMIN — на любой, OPERATOR — никак (403). Без токена — 401. Это запись, а не просмотр данных клиента,
 * поэтому {@code requireSelfOrStaff} (пускает весь персонал и пишет аудит чтения) здесь не подходит —
 * тот же приём, что в {@code ProfileResource.update} (B10).
 */
@Path("/api/v1/push")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Push Tokens", description = "Регистрация FCM push-токенов мобильных устройств")
public class PushTokenResource {

    @Inject
    PushNotificationService pushNotificationService;

    @Inject
    CurrentPrincipal currentPrincipal;

    @POST
    @Path("/register")
    @Operation(
            summary     = "Зарегистрировать push-токен устройства",
            description = "Сохраняет FCM push-токен клиента в Redis (TTL 30 дней). "
                    + "Вызывается при первом запуске мобильного приложения или при обновлении токена."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Токен успешно зарегистрирован",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = RegisterPushTokenResponse.class))),
            @APIResponse(responseCode = "400",
                    description = "clientId, pushToken или deviceType — пустые или отсутствуют; clientId не число",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @APIResponse(responseCode = "401", description = "Нет токена или он недействителен"),
            @APIResponse(responseCode = "403",
                    description = "USER регистрирует токен на чужой clientId; OPERATOR не допускается"),
            @APIResponse(responseCode = "500", description = "Ошибка записи в Redis",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorResponse.class)))
    })
    public Response registerPushToken(
            @RequestBody(description = "Данные push-токена устройства", required = true,
                    content = @Content(schema = @Schema(implementation = RegisterPushTokenRequest.class)))
            RegisterPushTokenRequest request) {

        if (request.clientId == null || request.clientId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("clientId must not be blank"))
                           .build();
        }
        long clientId;
        try {
            clientId = Long.parseLong(request.clientId);
        } catch (NumberFormatException e) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("clientId must be a number"))
                           .build();
        }

        // USER — только на свой clientId, ADMIN — на любой, OPERATOR → 403 (B12, design решение 3).
        // Нет принципала → 401 (AccessPolicy), роль не подходит → 403. Ничего не пишется ни в Redis, ни в аудит.
        BankPrincipal principal = currentPrincipal.principal();
        AccessPolicy.requireRole(principal, Role.USER, Role.ADMIN);
        if (principal.hasRole(Role.USER) && !Long.valueOf(clientId).equals(principal.profileId())) {
            throw new AccessDeniedException("Access denied");
        }

        if (request.pushToken == null || request.pushToken.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("pushToken must not be blank"))
                           .build();
        }
        if (request.deviceType == null || request.deviceType.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("deviceType must not be blank"))
                           .build();
        }

        // Канонический вид числа: ключ Redis и ответ строятся из проверенного clientId, а не из сырой строки ("042", "+42").
        String ownerKey = String.valueOf(clientId);

        pushNotificationService.registerPushToken(
                ownerKey,
                request.pushToken,
                request.deviceType
        );

        return Response.ok(new RegisterPushTokenResponse(
                "Push token registered successfully",
                ownerKey
        )).build();
    }
}


