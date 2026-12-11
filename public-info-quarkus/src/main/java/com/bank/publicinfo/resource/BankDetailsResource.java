package com.bank.publicinfo.resource;

import com.bank.publicinfo.dto.BankDetailsDto;
import com.bank.publicinfo.dto.PagedResponse;
import com.bank.publicinfo.service.BankDetailsService;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * Доступ (SPEC §2, B12): чтение справочника публично (путь указан в {@code bank.security.public-paths} с методом GET),
 * изменение (POST/PUT/DELETE) — только OPERATOR и ADMIN. Без токена мутация получает 401 от фильтра, с токеном USER — 403
 * от {@code requireStaff()}. GET-методы {@code BankAccess} не вызывают: на публичном пути принципала может не быть.
 */
@Path("/api/public-info/bank-details")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "BankDetails", description = "Банковские реквизиты")
public class BankDetailsResource {

    @Inject BankDetailsService service;
    @Inject BankAccess bankAccess;

    @GET
    public PagedResponse<BankDetailsDto> getAll(
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("20") int size) {
        return service.getAll(page, size);
    }

    @GET @Path("/{id}")
    public BankDetailsDto getById(@PathParam("id") Long id) {
        return service.getById(id);
    }

    @POST
    public Response create(@Valid BankDetailsDto dto) {
        bankAccess.requireStaff();
        return Response.status(201).entity(service.create(dto)).build();
    }

    @PUT @Path("/{id}")
    public BankDetailsDto update(@PathParam("id") Long id, @Valid BankDetailsDto dto) {
        bankAccess.requireStaff();
        dto.setId(id);
        return service.update(dto);
    }

    @DELETE @Path("/{id}")
    public Response delete(@PathParam("id") Long id) {
        bankAccess.requireStaff();
        service.deleteById(id);
        return Response.noContent().build();
    }
}


