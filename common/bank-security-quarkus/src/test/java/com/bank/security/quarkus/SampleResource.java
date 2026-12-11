package com.bank.security.quarkus;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;

/** Ресурс-образец: из его аннотаций {@code @Path} собирается шаблон пути для аудита. */
@Path("/api/v1")
public class SampleResource {

    @GET
    @Path("/clients/{profileId}/payments")
    public String payments() {
        return "";
    }

    @GET
    public String root() {
        return "";
    }
}

