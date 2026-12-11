package com.bank.profile.resource;

import com.bank.profile.dto.ErrorDto;
import com.bank.profile.dto.PagedProfileResponse;
import com.bank.profile.dto.ProfileDto;
import com.bank.profile.service.ProfileService;
import com.bank.security.AccessDeniedException;
import com.bank.security.AccessPolicy;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.quarkus.BankAccess;
import com.bank.security.quarkus.CurrentPrincipal;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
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
import org.eclipse.microprofile.openapi.annotations.parameters.RequestBody;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@OpenAPIDefinition(info = @Info(
        title       = "Profile Service API",
        version     = "1.0",
        description = "CRUD-управление профилями пользователей XYZ-Bank: паспорт, ИНН, СНИЛС, email, телефон.",
        contact     = @Contact(name = "XYZ-Bank Platform Team")
))
@Path("/api/profiles")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Profiles", description = "Профили пользователей банка")
public class ProfileResource {

    @Inject
    ProfileService profileService;

    @Inject
    BankAccess bankAccess;

    @Inject
    CurrentPrincipal currentPrincipal;

    // ── GET (paginated) ───────────────────────────────────────────────────────

    @GET
    @Operation(
            summary     = "Получить список профилей (с пагинацией)",
            description = "Возвращает активные профили постранично. "
                    + "Удалённые (soft delete) не включаются."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Страница профилей",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = PagedProfileResponse.class))),
            @APIResponse(responseCode = "400", description = "Некорректные параметры пагинации",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public Response getAll(
            @Parameter(description = "Номер страницы (0-based)", example = "0")
            @QueryParam("page") @DefaultValue("0") int page,
            @Parameter(description = "Размер страницы (1–100)", example = "20")
            @QueryParam("size") @DefaultValue("20") int size) {

        // Только персонал (B10, design решение 2): список всех клиентов — не данные одного клиента,
        // поэтому аудит не пишется (BankAccess.requireStaff()).
        bankAccess.requireStaff();

        if (size < 1 || size > 100) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(ErrorDto.of("size must be between 1 and 100"))
                           .build();
        }
        if (page < 0) {
            return Response.status(Response.Status.BAD_REQUEST)
                           .entity(ErrorDto.of("page must be >= 0"))
                           .build();
        }
        return Response.ok(profileService.getPage(page, size)).build();
    }

    // ── GET by ID ─────────────────────────────────────────────────────────────

    @GET
    @Path("/{id}")
    @Operation(summary = "Получить профиль по ID",
               description = "Возвращает активный профиль по ID. Возвращает 404 для удалённых.")
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Профиль найден",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ProfileDto.class))),
            @APIResponse(responseCode = "404", description = "Профиль не найден или удалён",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public ProfileDto getById(
            @Parameter(description = "ID профиля", required = true, example = "1")
            @PathParam("id") Long id) {
        // profile.id == profileId из токена (B10, design решение 2–3): свой профиль или персонал
        // (аудит персонала — автоматически, BankAccess.requireSelfOrStaff). Чужой профиль у USER —
        // 403 (не 404): решение по умолчанию, подлежит подтверждению владельцем (design, п. 3).
        bankAccess.requireSelfOrStaff(id);
        return profileService.get(id);
    }

    // ── POST ──────────────────────────────────────────────────────────────────

    @POST
    @Operation(summary = "Создать профиль",
               description = "Создаёт новый профиль. Email, ИНН, СНИЛС — уникальны.")
    @APIResponses({
            @APIResponse(responseCode = "201", description = "Профиль создан",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ProfileDto.class))),
            @APIResponse(responseCode = "400", description = "Ошибка валидации",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class))),
            @APIResponse(responseCode = "409", description = "Email/ИНН/СНИЛС уже существует",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public Response create(
            @RequestBody(description = "Данные нового профиля", required = true,
                    content = @Content(schema = @Schema(implementation = ProfileDto.class)))
            @Valid ProfileDto dto) {
        // Только ADMIN (B10, tasks.md §2): клиентские профили создаются регистрацией
        // (RegistrationConsumer), этот путь — для административного заведения профиля.
        bankAccess.requireAdmin();
        return Response.status(Response.Status.CREATED)
                       .entity(profileService.create(dto))
                       .build();
    }

    // ── PUT ───────────────────────────────────────────────────────────────────

    @PUT
    @Path("/{id}")
    @Operation(summary = "Обновить профиль",
               description = "Обновляет активный профиль. Уникальность email/ИНН/СНИЛС проверяется.")
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Профиль обновлён",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ProfileDto.class))),
            @APIResponse(responseCode = "400", description = "Ошибка валидации",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class))),
            @APIResponse(responseCode = "404", description = "Профиль не найден или удалён",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class))),
            @APIResponse(responseCode = "409", description = "Email/ИНН/СНИЛС уже занят другим профилем",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public ProfileDto update(
            @Parameter(description = "ID профиля", required = true, example = "1")
            @PathParam("id") Long id,
            @RequestBody(description = "Обновлённые данные", required = true,
                    content = @Content(schema = @Schema(implementation = ProfileDto.class)))
            @Valid ProfileDto dto) {
        // USER свой, ADMIN любой; OPERATOR → 403 (B10, design решение 2, из «Итога» B9).
        // requireSelfOrStaff сюда не подходит: он пропускает OPERATOR и пишет аудит персонала
        // для запроса, который должен закончиться 403 (design решение 2, п. 3).
        BankPrincipal principal = currentPrincipal.principal();
        AccessPolicy.requireRole(principal, Role.USER, Role.ADMIN);
        if (principal.hasRole(Role.USER) && !id.equals(principal.profileId())) {
            throw new AccessDeniedException("Access denied");
        }
        return profileService.update(id, dto);
    }

    // ── DELETE (soft) ─────────────────────────────────────────────────────────

    @DELETE
    @Path("/{id}")
    @Operation(
            summary     = "Soft delete профиля",
            description = "Помечает профиль как удалённый (устанавливает deleted_at/deleted_by). "
                    + "Физически данные не удаляются. Связанные AccountDetails и Passport сохраняются. "
                    + "Актор берётся из заголовка X-Deleted-By (по умолчанию SYSTEM)."
    )
    @APIResponses({
            @APIResponse(responseCode = "204", description = "Профиль помечен как удалённый"),
            @APIResponse(responseCode = "404", description = "Профиль не найден или уже удалён",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public Response delete(
            @Parameter(description = "ID профиля", required = true, example = "1")
            @PathParam("id") Long id,
            @Parameter(description = "Логин актора для аудита (необязательный)")
            @HeaderParam("X-Deleted-By") String deletedBy) {
        // Только ADMIN (B10, tasks.md §2).
        bankAccess.requireAdmin();
        profileService.delete(id, deletedBy);
        return Response.noContent().build();
    }

    // ── RESTORE ───────────────────────────────────────────────────────────────

    @POST
    @Path("/{id}/restore")
    @Consumes(MediaType.WILDCARD)
    @Operation(
            summary     = "Восстановить удалённый профиль",
            description = "Сбрасывает deleted_at и deleted_by. Профиль снова становится активным."
    )
    @APIResponses({
            @APIResponse(responseCode = "200", description = "Профиль восстановлен",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ProfileDto.class))),
            @APIResponse(responseCode = "400", description = "Профиль не был удалён",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class))),
            @APIResponse(responseCode = "404", description = "Профиль не найден",
                    content = @Content(mediaType = MediaType.APPLICATION_JSON,
                            schema = @Schema(implementation = ErrorDto.class)))
    })
    public Response restore(
            @Parameter(description = "ID профиля", required = true, example = "1")
            @PathParam("id") Long id) {
        // Только ADMIN (B10, tasks.md §2).
        bankAccess.requireAdmin();
        return Response.ok(profileService.restore(id)).build();
    }
}


