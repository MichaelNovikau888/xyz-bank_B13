package com.bank.security.quarkus;

import com.bank.security.BankPrincipal;
import com.bank.security.JwtVerifier;
import com.bank.security.UnauthorizedException;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.ext.Provider;

/**
 * Проверяет {@code Authorization: Bearer …} через {@link JwtVerifier} из core (единственная реализация проверки
 * токена для Spring, Quarkus и authorization) и кладёт субъекта в {@link CurrentPrincipal}. Запрет по умолчанию.
 *
 * <ul>
 *   <li>Обычный путь: нет токена или он невалиден (подпись, срок, iss, aud, typ, роли, profileId) → сразу 401,
 *       до ресурса. Причина клиенту не раскрывается.</li>
 *   <li>Публичный путь ({@link PublicPaths}): токен читается всё равно. Нет токена или он невалиден — запрос идёт
 *       дальше анонимно, не блокируется (клиент с просроченным токеном всё равно должен вызвать публичный путь,
 *       например логин). Валидный токен кладёт субъекта в контекст: на публичном {@code GET} и защищённом
 *       {@code POST}/{@code PUT}/{@code DELETE} одного ресурса USER-токен даёт 403, а не 401 (B12, public-info).</li>
 * </ul>
 *
 * <p>Отказ — исключение {@link UnauthorizedException}: ответ (401, {@code WWW-Authenticate: Bearer}, тело §4.2)
 * строит {@link BankSecurityExceptionMapper}, поэтому формат ответа один на весь сервис. Токен нигде не логируется.
 */
@Provider
@Priority(Priorities.AUTHENTICATION)
public class BankJwtFilter implements ContainerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtVerifier verifier;
    private final PublicPaths publicPaths;
    private final CurrentPrincipal current;

    /** Доступен после сопоставления запроса с ресурсом (фильтр не {@code @PreMatching}); нужен только для аудита. */
    @Context
    ResourceInfo resourceInfo;

    @Inject
    public BankJwtFilter(JwtVerifier verifier, PublicPaths publicPaths, CurrentPrincipal current) {
        this.verifier = verifier;
        this.publicPaths = publicPaths;
        this.current = current;
    }

    @Override
    public void filter(ContainerRequestContext context) {
        UriInfo uriInfo = context.getUriInfo();
        String method = context.getMethod();
        boolean isPublic = publicPaths.matches(method, uriInfo.getPath());

        String header = context.getHeaderString(HttpHeaders.AUTHORIZATION);
        BankPrincipal principal = null;
        if (isBearer(header)) {
            try {
                principal = verifier.verify(header);
            } catch (UnauthorizedException e) {
                if (!isPublic) {
                    throw new UnauthorizedException("Invalid or expired token");
                }
                // на публичном пути битый/просроченный токен не блокирует доступ
            }
        }
        if (principal == null) {
            if (!isPublic) {
                throw new UnauthorizedException("Authentication required");
            }
            return; // публичный путь, анонимно
        }
        RequestDescriptor descriptor = RequestDescriptor.of(method, uriInfo, resourceInfo);
        current.attach(principal, descriptor.action(), descriptor.resource());
    }

    private static boolean isBearer(String header) {
        return header != null && header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length());
    }
}

