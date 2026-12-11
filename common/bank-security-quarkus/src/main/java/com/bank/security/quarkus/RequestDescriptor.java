package com.bank.security.quarkus;

import jakarta.ws.rs.Path;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.UriInfo;

import java.lang.reflect.Method;
import java.net.URI;

/**
 * Описание запроса для аудита доступа персонала (SPEC §4.4): {@code action} = HTTP-метод + шаблон пути
 * ({@code GET /api/v1/clients/{profileId}/payments}), {@code resource} = фактический URI без query.
 *
 * <p>Шаблон собирается из {@code @Path} класса и метода ресурса ({@link ResourceInfo}), путь — относительно базового
 * URI, как и у Spring-сервисов без context-path. Если ресурс не определён (или аннотаций {@code @Path} нет) —
 * вместо шаблона берётся фактический путь: аудит не должен падать из-за недоступности {@code ResourceInfo}.
 */
record RequestDescriptor(String action, String resource) {

    static final RequestDescriptor UNKNOWN = new RequestDescriptor("UNKNOWN", "");

    static RequestDescriptor of(String httpMethod, UriInfo uriInfo, ResourceInfo resourceInfo) {
        String rawPath = rawPath(uriInfo);
        String template = template(resourceInfo);
        String method = httpMethod == null || httpMethod.isBlank() ? "UNKNOWN" : httpMethod;
        return new RequestDescriptor(method + " " + (template != null ? template : rawPath), rawPath);
    }

    /** Шаблон пути ресурса или {@code null}, если определить его не удалось. */
    static String template(ResourceInfo resourceInfo) {
        if (resourceInfo == null) {
            return null;
        }
        try {
            Class<?> resourceClass = resourceInfo.getResourceClass();
            Method resourceMethod = resourceInfo.getResourceMethod();
            String classPath = classPath(resourceClass);
            Path methodAnnotation = resourceMethod == null ? null : resourceMethod.getAnnotation(Path.class);
            String methodPath = methodAnnotation == null ? null : methodAnnotation.value();
            if (classPath == null && methodPath == null) {
                return null;
            }
            return join(classPath, methodPath);
        } catch (RuntimeException e) {
            return null; // ResourceInfo недоступен для этого запроса — берём фактический путь
        }
    }

    private static String classPath(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Path path = c.getAnnotation(Path.class);
            if (path != null) {
                return path.value();
            }
        }
        return null;
    }

    private static String join(String first, String second) {
        StringBuilder sb = new StringBuilder();
        for (String part : new String[]{first, second}) {
            if (part == null) {
                continue;
            }
            String trimmed = part.trim();
            while (trimmed.startsWith("/")) {
                trimmed = trimmed.substring(1);
            }
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            if (!trimmed.isEmpty()) {
                sb.append('/').append(trimmed);
            }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    /** Исходный (не декодированный) путь: управляющих символов в нём быть не может, в лог аудита он попадает безопасно. */
    private static String rawPath(UriInfo uriInfo) {
        try {
            URI uri = uriInfo.getRequestUri();
            String raw = uri == null ? null : uri.getRawPath();
            return raw == null ? "" : raw;
        } catch (RuntimeException e) {
            return "";
        }
    }
}

