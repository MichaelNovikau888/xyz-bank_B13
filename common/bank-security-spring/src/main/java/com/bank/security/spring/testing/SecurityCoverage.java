package com.bank.security.spring.testing;

import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * ТОЛЬКО ДЛЯ ТЕСТОВ. Защита от забытой проверки доступа (SPEC §8, B2): цепочка безопасности пускает любого
 * аутентифицированного, поэтому метод контроллера без явной аннотации даёт USER'у доступ к чужим данным.
 *
 * <p>Использование (по одному тесту на сервис, {@code ControllerSecurityCoverageTest}):
 * <pre>
 * &#64;Autowired RequestMappingHandlerMapping mapping;
 * &#64;Test void everyHandlerHasExplicitAccessRule() {
 *     SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of());
 * }
 * </pre>
 *
 * <p>Явной аннотацией считаются {@code @PreAuthorize}, {@code @PermitAll}, {@code @DenyAll} на методе либо на
 * классе контроллера. Исключения — {@code ИмяКласса#метод} или {@code полное.имя.Класса#метод}; каждое — осознанное
 * решение, его место в обзоре кода. Инфраструктурные обработчики Spring Boot и springdoc ({@code /error},
 * {@code /v3/api-docs}) не проверяются: они публичны по построению ({@link com.bank.security.spring.PublicPaths}).
 */
public final class SecurityCoverage {

    private static final List<Class<? extends Annotation>> ACCESS_ANNOTATIONS =
            List.of(PreAuthorize.class, PermitAll.class, DenyAll.class);
    private static final List<String> INFRASTRUCTURE_PACKAGES = List.of("org.springframework.boot.", "org.springdoc.");

    private SecurityCoverage() {
    }

    /**
     * @throws AssertionError есть метод контроллера без явной аннотации доступа (в сообщении — список методов)
     */
    public static void assertAllHandlersAnnotated(RequestMappingHandlerMapping mapping, Set<String> exclusions) {
        Objects.requireNonNull(mapping, "mapping");
        Set<String> excluded = exclusions == null ? Set.of() : exclusions;

        List<String> violations = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = entry.getValue();
            Class<?> type = handler.getBeanType();
            Method method = handler.getMethod();
            if (isInfrastructure(type)) {
                continue;
            }
            String qualified = type.getName() + "#" + method.getName();
            String simple = type.getSimpleName() + "#" + method.getName();
            if (excluded.contains(qualified) || excluded.contains(simple)) {
                continue;
            }
            if (!hasAccessAnnotation(method, type)) {
                violations.add(qualified + "  " + entry.getKey());
            }
        }

        if (!violations.isEmpty()) {
            violations.sort(String::compareTo);
            throw new AssertionError("Методы контроллеров без явной аннотации доступа ("
                    + "@PreAuthorize / @PermitAll / @DenyAll): " + violations.size() + "\n  "
                    + String.join("\n  ", violations)
                    + "\nДобавьте аннотацию (правила — SPEC §8, B2) либо внесите метод в исключения осознанно.");
        }
    }

    private static boolean isInfrastructure(Class<?> type) {
        String name = type.getName();
        return INFRASTRUCTURE_PACKAGES.stream().anyMatch(name::startsWith);
    }

    private static boolean hasAccessAnnotation(Method method, Class<?> type) {
        for (Class<? extends Annotation> annotation : ACCESS_ANNOTATIONS) {
            if (AnnotatedElementUtils.hasAnnotation(method, annotation)
                    || AnnotatedElementUtils.hasAnnotation(type, annotation)) {
                return true;
            }
        }
        return false;
    }
}

