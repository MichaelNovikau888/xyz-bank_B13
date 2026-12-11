package com.bank.notification.client;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.faulttolerance.Fallback;
import org.eclipse.microprofile.faulttolerance.Timeout;
import org.eclipse.microprofile.rest.client.annotation.RegisterProvider;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

/**
 * MicroProfile REST-клиент к profile-service.
 *
 * <p>Базовый URL задаётся в application.properties:
 * {@code quarkus.rest-client.profile-api.url=${PROFILE_SERVICE_URL:http://localhost:8089}}.
 *
 * <p>Авторизация (№101): {@link ProfileServiceAuthFilter} добавляет токен роли USER,
 * выпущенный на запрашиваемый profileId.
 *
 * <p>Fault tolerance:
 * {@code @Timeout(2000)} не блокирует notification-service, если profile упал.
 * {@code @Fallback} возвращает null (ClientService пропустит email), но причину пишет в лог
 * ({@link ProfileFallbackHandler}).
 */
@Path("/api/profiles")
@RegisterRestClient(configKey = "profile-api")
@RegisterProvider(ProfileServiceAuthFilter.class)
@Produces(MediaType.APPLICATION_JSON)
public interface ProfileServiceClient {

    /**
     * Возвращает профиль клиента по id.
     */
    @GET
    @Path("/{id}")
    @Timeout(2000)
    @Fallback(ProfileFallbackHandler.class)
    ProfileDto getById(@PathParam("id") long id);

    /**
     * DTO для получения email из profile-service.
     * Содержит только поля, нужные notification-service, весь ProfileDto не тянем.
     */
    record ProfileDto(Long id, String email, String phoneNumber, String nameOnCard) {}
}
