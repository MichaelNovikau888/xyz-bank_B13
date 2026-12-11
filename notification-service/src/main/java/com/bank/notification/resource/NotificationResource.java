package com.bank.notification.resource;

import com.bank.notification.dto.ErrorResponse;
import com.bank.notification.dto.NotificationRecordDto;
import com.bank.notification.dto.PagedResponse;
import com.bank.notification.entity.NotificationRecord;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.OpenAPIDefinition;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.info.Contact;
import org.eclipse.microprofile.openapi.annotations.info.Info;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.logging.Logger;

import java.util.List;

/**
 * REST API для просмотра истории уведомлений клиента.
 *
 * <p>GET /api/v1/notifications/{clientId}?page=0&amp;size=20 —
 * возвращает только финальные статусы (COMPLETED, FAILED, CANCELLED, BLOCKED),
 * отсортированные по дате уведомления (новые первые).
 *
 * <p>Доступ (SPEC §2, B12): клиент видит только свои уведомления ({@code clientId} = {@code profileId} из токена),
 * OPERATOR и ADMIN — любого клиента (чтение чужих данных персоналом аудируется). Без токена — 401.
 */
@OpenAPIDefinition(info = @Info(
        title       = "Notification Service API",
        version     = "1.0",
        description = "Просмотр истории уведомлений клиента и регистрация push-токенов.",
        contact     = @Contact(name = "XYZ-Bank Platform Team")
))
@Path("/api/v1/notifications")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Notifications", description = "История уведомлений клиента")
public class NotificationResource {

    private static final Logger LOG = Logger.getLogger(NotificationResource.class);

    @Inject
    BankAccess bankAccess;

    @GET
    @Path("/{clientId}")
    @Operation(
            summary     = "История уведомлений клиента",
            description = "Возвращает постраничный список финальных уведомлений клиента "
                    + "(COMPLETED, FAILED, CANCELLED, BLOCKED), отсортированных от новых к старым."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Список уведомлений клиента",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = PagedResponse.class))),
            @APIResponse(responseCode = "400",
                    description = "clientId пустой или не число, либо size вне диапазона 1–100",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorResponse.class))),
            @APIResponse(responseCode = "401", description = "Нет токена или он недействителен"),
            @APIResponse(responseCode = "403", description = "Клиент запрашивает уведомления другого клиента"),
            @APIResponse(responseCode = "404", description = "Клиент с таким clientId не найден",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorResponse.class)))
    })
    public Response getNotifications(
            @Parameter(description = "Идентификатор клиента (profileId, число)", required = true, example = "42")
            @PathParam("clientId") String clientId,
            @Parameter(description = "Номер страницы (0-based)", example = "0")
            @QueryParam("page") @DefaultValue("0") int page,
            @Parameter(description = "Размер страницы (1–100)", example = "20")
            @QueryParam("size") @DefaultValue("20") int size) {

        if (clientId == null || clientId.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("clientId must not be blank"))
                           .build();
        }
        long profileId;
        try {
            profileId = Long.parseLong(clientId);
        } catch (NumberFormatException e) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("clientId must be a number"))
                           .build();
        }

        // Своё (USER, profileId из токена) или любое (staff, с аудитом). Нет токена — 401, чужой клиент — 403.
        bankAccess.requireSelfOrStaff(profileId);

        if (size < 1 || size > 100) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(new ErrorResponse("size must be between 1 and 100"))
                           .build();
        }

        // Ищем по каноническому виду числа ("042" и "+42" → "42"): проверенный profileId и ключ запроса — одно и то же,
        // иначе строка, разобранная как «свой id», могла бы совпасть с записью другого владельца.
        String ownerKey = String.valueOf(profileId);

        List<NotificationRecord> records =
                NotificationRecord.findByClientIdPaged(ownerKey, page, size);
        long total = NotificationRecord.countByClientId(ownerKey);

        LOG.debugf("Fetched %d notification records for client_id=%s (page=%d, size=%d)",
                records.size(), ownerKey, page, size);

        List<NotificationRecordDto> dtos = records.stream()
                .map(NotificationRecordDto::from)
                .toList();

        return Response.ok(new PagedResponse<>(dtos, total, page, size)).build();
    }
}


