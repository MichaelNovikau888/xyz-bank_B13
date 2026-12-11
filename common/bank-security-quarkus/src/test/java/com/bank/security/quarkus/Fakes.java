package com.bank.security.quarkus;

import com.bank.security.StaffAccessAuditor;
import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ResourceInfo;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.config.Config;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.util.Map;
import java.util.Optional;

/**
 * Заглушки интерфейсов JAX-RS/CDI/MicroProfile на {@link Proxy}: Quarkus в тестах не запускается (design п. 9).
 * Вызов метода, который тест не предусмотрел, падает с {@link UnsupportedOperationException}.
 */
final class Fakes {

    private Fakes() {
    }

    /** @param authorization значение заголовка {@code Authorization} или {@code null} */
    static ContainerRequestContext request(String httpMethod, String path, String authorization) {
        UriInfo uriInfo = proxy(UriInfo.class, (self, method, args) -> switch (method.getName()) {
            case "getPath" -> path;
            case "getRequestUri" -> URI.create("http://localhost:8080" + path);
            default -> throw unsupported(method);
        });
        return proxy(ContainerRequestContext.class, (self, method, args) -> switch (method.getName()) {
            case "getMethod" -> httpMethod;
            case "getUriInfo" -> uriInfo;
            case "getHeaderString" -> "Authorization".equalsIgnoreCase((String) args[0]) ? authorization : null;
            default -> throw unsupported(method);
        });
    }

    static ResourceInfo resource(Class<?> type, String methodName) {
        Method target = null;
        for (Method candidate : type.getDeclaredMethods()) {
            if (candidate.getName().equals(methodName)) {
                target = candidate;
            }
        }
        Method found = target;
        return proxy(ResourceInfo.class, (self, method, args) -> switch (method.getName()) {
            case "getResourceClass" -> type;
            case "getResourceMethod" -> found;
            default -> throw unsupported(method);
        });
    }

    /** {@code Instance<StaffAccessAuditor>} без бинов (сервис свой аудитор не объявил) или с одним. */
    @SuppressWarnings("unchecked")
    static Instance<StaffAccessAuditor> auditors(StaffAccessAuditor bean) {
        return proxy(Instance.class, (self, method, args) -> switch (method.getName()) {
            case "isUnsatisfied" -> bean == null;
            case "get" -> bean;
            default -> throw unsupported(method);
        });
    }

    /** Config из словаря; массивы — через запятую, как в MicroProfile Config. */
    static Config config(Map<String, String> values) {
        return proxy(Config.class, (self, method, args) -> {
            if (!method.getName().equals("getOptionalValue")) {
                throw unsupported(method);
            }
            String value = values.get((String) args[0]);
            if (value == null) {
                return Optional.empty();
            }
            if (args[1] == String[].class) {
                return Optional.of(value.split(","));
            }
            return Optional.of(value);
        });
    }

    /**
     * Config, у которого чтение {@code failingProperty} бросает исключение (нераскрытое «${...}» в SmallRye Config);
     * остальные свойства не заданы.
     */
    static Config configThrowing(String failingProperty, RuntimeException failure) {
        return proxy(Config.class, (self, method, args) -> {
            if (!method.getName().equals("getOptionalValue")) {
                throw unsupported(method);
            }
            if (failingProperty.equals(args[0])) {
                throw failure;
            }
            return Optional.empty();
        });
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<?> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    private static UnsupportedOperationException unsupported(Method method) {
        return new UnsupportedOperationException("Not stubbed: " + method.getName());
    }
}

