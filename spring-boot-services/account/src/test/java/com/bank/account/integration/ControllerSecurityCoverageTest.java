package com.bank.account.integration;

import com.bank.security.spring.testing.SecurityCoverage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;

/**
 * Защита от забытой проверки доступа (SPEC B2/B7): у каждого метода контроллера account есть явная аннотация
 * доступа ({@code @PreAuthorize} / {@code @PermitAll} / {@code @DenyAll}). Без неё цепочка безопасности пустила бы
 * любого аутентифицированного — в том числе USER к чужим данным.
 *
 * <p>Исключений нет: карты ({@code CreditCardController}, {@code ClientCardsController}) закрыты в B8.
 */
@DisplayName("Security coverage — контроллеры account")
class ControllerSecurityCoverageTest extends AbstractIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    @DisplayName("У каждого метода каждого контроллера есть явная аннотация доступа (исключений нет)")
    void everyControllerMethodHasExplicitAccessRule() {
        SecurityCoverage.assertAllHandlersAnnotated(handlerMapping, Set.of());
    }
}
