package com.bank.payment.integration;

import com.bank.security.spring.testing.SecurityCoverage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;

/**
 * Защита от забытой проверки доступа (SPEC B2/B6): у каждого метода контроллера payment-api есть явная
 * аннотация доступа ({@code @PreAuthorize} / {@code @PermitAll} / {@code @DenyAll}). Без неё цепочка безопасности
 * пустила бы любого аутентифицированного — в том числе USER к чужим данным. Исключений нет.
 */
@DisplayName("Security coverage — контроллеры payment-api")
class ControllerSecurityCoverageTest extends AbstractIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("У каждого метода контроллера есть явная аннотация доступа")
    void everyControllerMethodHasExplicitAccessRule() {
        SecurityCoverage.assertAllHandlersAnnotated(handlerMapping, Set.of());
    }
}

