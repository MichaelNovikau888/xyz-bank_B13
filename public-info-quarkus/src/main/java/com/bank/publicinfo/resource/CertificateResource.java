package com.bank.publicinfo.resource;

import com.bank.publicinfo.dto.CertificateDto;
import com.bank.publicinfo.service.CertificateService;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import java.util.List;

/**
 * Доступ (SPEC §2, B12): чтение справочника публично (путь указан в {@code bank.security.public-paths} с методом GET),
 * изменение (POST/PUT/DELETE) — только OPERATOR и ADMIN. Без токена мутация получает 401 от фильтра, с токеном USER — 403
 * от {@code requireStaff()}. GET-методы {@code BankAccess} не вызывают: на публичном пути принципала может не быть.
 */
@Path("/api/public-info/certificates")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
@Tag(name = "Certificates", description = "Сертификаты банка")
public class CertificateResource {

    @Inject CertificateService service;
    @Inject BankAccess bankAccess;

    @GET
    public List<CertificateDto> getByBank(@QueryParam("bankDetailsId") Long bankDetailsId) {
        return service.getByBankDetails(bankDetailsId);
    }

    @GET @Path("/{id}")
    public CertificateDto getById(@PathParam("id") Long id) { return service.getById(id); }

    @POST
    public Response create(CertificateDto dto) {
        bankAccess.requireStaff();
        return Response.status(201).entity(service.create(dto)).build();
    }

    @PUT @Path("/{id}")
    public CertificateDto update(@PathParam("id") Long id, CertificateDto dto) {
        bankAccess.requireStaff();
        dto.setId(id); return service.update(dto);
    }

    @DELETE @Path("/{id}")
    public Response delete(@PathParam("id") Long id) {
        bankAccess.requireStaff();
        service.deleteById(id); return Response.noContent().build();
    }
}


