package com.bank.history.resource;

import com.bank.history.dto.HistoryDto;
import com.bank.history.dto.PagedResponse;
import com.bank.history.dto.ErrorResponse;
import com.bank.history.service.HistoryService;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.executable.ExecutableType;
import jakarta.validation.executable.ValidateOnExecution;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.OpenAPIDefinition;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SchemaType;
import org.eclipse.microprofile.openapi.annotations.info.Contact;
import org.eclipse.microprofile.openapi.annotations.info.Info;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

/**
 * REST-ресурс истории событий.
 *
 * <p>Доступ (SPEC §2, блок B11): журнал событий банка — только OPERATOR и ADMIN; USER → 403, без токена → 401
 * (токен проверяет {@code BankJwtFilter}). Проверка — {@code bankAccess.requireStaff()} первой строкой каждого метода.
 * Аудит доступа не пишется: история — общий журнал, а не данные одного клиента (SPEC §4.4).
 *
 * Эндпоинты:
 *   GET /api/history                          — все события (пагинация)
 *   GET /api/history/service/{name}           — по имени сервиса (пагинация)
 *   GET /api/history/type/{eventType}         — по типу события (пагинация)
 *   GET /api/history/transfer/{id}            — по ID аудита перевода (пагинация)
 *   GET /api/history/recent?limit=N           — последние N событий (без пагинации)
 */
@OpenAPIDefinition(info = @Info(
    title       = "History Service API",
    version     = "1.0",
    description = "Аудит-журнал всех событий XYZ-Bank: переводы, платежи, профили, antifraud.",
    contact     = @Contact(name = "XYZ-Bank Platform Team")
))
@Path("/api/history")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "History", description = "История всех операций системы")
@ValidateOnExecution(type = ExecutableType.ALL)
public class HistoryResource {

    @Inject
    HistoryService historyService;

    @Inject
    BankAccess bankAccess;

    @GET
    @Operation(
        summary = "Все события (с пагинацией)",
        description = "Возвращает историю событий постранично, отсортированную от новых к старым"
    )
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Список событий",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = PagedResponse.class))),
        @APIResponse(responseCode = "400", description = "Некорректные параметры пагинации",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PagedResponse<HistoryDto> getAll(
            @Parameter(description = "Номер страницы (0-based)")
            @QueryParam("page") @DefaultValue("0") @Min(0) int page,
            @Parameter(description = "Размер страницы (1–200)")
            @QueryParam("size") @DefaultValue("20") @Min(1) @Max(200) int size) {
        bankAccess.requireStaff();
        return historyService.getAuditHistory(page, size);
    }

    @GET
    @Path("/service/{name}")
    @Operation(summary = "События по имени сервиса (с пагинацией)",
               description = "Фильтрация по полю serviceName. Например: account, transfer, antifraud.")
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Список событий выбранного сервиса",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = PagedResponse.class))),
        @APIResponse(responseCode = "400", description = "Некорректные параметры",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class))),
        @APIResponse(responseCode = "404", description = "Сервис с таким именем не найден",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PagedResponse<HistoryDto> getByService(
            @Parameter(description = "Имя сервиса (например: account, transfer, antifraud)")
            @PathParam("name") String name,
            @QueryParam("page") @DefaultValue("0") @Min(0) int page,
            @QueryParam("size") @DefaultValue("20") @Min(1) @Max(200) int size) {
        bankAccess.requireStaff();
        return historyService.getAuditHistoryByServiceName(name, page, size);
    }

    @GET
    @Path("/type/{eventType}")
    @Operation(summary = "События по типу (с пагинацией)",
               description = "Фильтрация по полю eventType. Например: AccountCreated, CardTransferCreated.")
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Список событий выбранного типа",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = PagedResponse.class))),
        @APIResponse(responseCode = "400", description = "Некорректные параметры",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PagedResponse<HistoryDto> getByType(
            @Parameter(description = "Тип события (например: AccountCreated, CardTransferCreated)")
            @PathParam("eventType") String eventType,
            @QueryParam("page") @DefaultValue("0") @Min(0) int page,
            @QueryParam("size") @DefaultValue("20") @Min(1) @Max(200) int size) {
        bankAccess.requireStaff();
        return historyService.getAuditHistoryByEventType(eventType, page, size);
    }

    @GET
    @Path("/transfer/{transferAuditId}")
    @Operation(summary = "События по ID аудита трансфера (с пагинацией)",
               description = "Возвращает все события, связанные с указанным ID аудита перевода.")
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Список событий по ID аудита трансфера",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = PagedResponse.class))),
        @APIResponse(responseCode = "400", description = "Некорректный ID или параметры пагинации",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class))),
        @APIResponse(responseCode = "404", description = "Аудит перевода не найден",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class)))
    })
    public PagedResponse<HistoryDto> getByTransferId(
            @Parameter(description = "ID аудита перевода (transferAuditId из таблицы history)")
            @PathParam("transferAuditId") Long transferAuditId,
            @QueryParam("page") @DefaultValue("0") @Min(0) int page,
            @QueryParam("size") @DefaultValue("20") @Min(1) @Max(200) int size) {
        bankAccess.requireStaff();
        return historyService.getAuditHistoryByTransferId(transferAuditId, page, size);
    }

    /**
     * Последние N событий — удобно для дашбордов и мониторинга.
     * Использует {@link com.bank.history.repository.HistoryRepository#findRecentEvents}.
     *
     * GET /api/history/recent?limit=10
     */
    @GET
    @Path("/recent")
    @Operation(
        summary = "Последние N событий",
        description = "Возвращает последние N событий без пагинации. Максимум 100."
    )
    @APIResponses({
        @APIResponse(responseCode = "200", description = "Список последних событий",
            content = @Content(mediaType = "application/json",
                schema = @Schema(type = SchemaType.ARRAY, implementation = HistoryDto.class))),
        @APIResponse(responseCode = "400", description = "limit вне допустимого диапазона (1–100)",
            content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = ErrorResponse.class)))
    })
    public List<HistoryDto> getRecent(
            @Parameter(description = "Количество событий (1–100)")
            @QueryParam("limit") @DefaultValue("10") @Min(1) @Max(100) int limit) {
        bankAccess.requireStaff();
        return historyService.getRecentEvents(limit);
    }
}


