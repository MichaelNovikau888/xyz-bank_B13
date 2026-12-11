package com.bank.publicinfo.resource;

import com.bank.publicinfo.dto.ATMDto;
import com.bank.publicinfo.service.ATMService;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import java.util.List;

/**
 * Доступ (SPEC §2, B12): чтение справочника публично (путь указан в {@code bank.security.public-paths} с методом GET),
 * изменение (POST/PUT/DELETE) — только OPERATOR и ADMIN. Без токена мутация получает 401 от фильтра, с токеном USER — 403
 * от {@code requireStaff()}. GET-методы {@code BankAccess} не вызывают: на публичном пути принципала может не быть.
 */
@Path("/api/public-info/atms")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "ATMs", description = "Банкоматы")
public class ATMResource {

    @Inject ATMService service;
    @Inject BankAccess bankAccess;

    @GET
    public List<ATMDto> getByBranch(@QueryParam("branchId") Long branchId) {
        return service.getByBranch(branchId);
    }

    @GET @Path("/{id}")
    public ATMDto getById(@PathParam("id") Long id) {
        return service.getById(id);
    }

    @POST
    public Response create(@Valid ATMDto dto) {
        bankAccess.requireStaff();
        return Response.status(201).entity(service.create(dto)).build();
    }

    @PUT @Path("/{id}")
    public ATMDto update(@PathParam("id") Long id, @Valid ATMDto dto) {
        bankAccess.requireStaff();
        dto.setId(id);
        return service.update(dto);
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") Long id) {
        bankAccess.requireStaff();
        service.deleteById(id);
        return Response.noContent().build();
    }
}


