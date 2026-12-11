package com.bank.authorization.integration;

import com.bank.security.spring.testing.SecurityCoverage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;

/**
 * Защита от забытой проверки доступа (SPEC B2/B3): у каждого метода контроллера authorization есть явная
 * аннотация доступа ({@code @PreAuthorize} / {@code @PermitAll} / {@code @DenyAll}). Исключений нет.
 */
@DisplayName("Security coverage — контроллеры authorization")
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


