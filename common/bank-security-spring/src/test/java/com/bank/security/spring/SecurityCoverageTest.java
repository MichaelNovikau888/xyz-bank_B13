package com.bank.security.spring;

import com.bank.security.spring.testing.SecurityCoverage;
import jakarta.annotation.security.DenyAll;
import jakarta.annotation.security.PermitAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityCoverageTest {

    // ── на контроллерах, собранных вручную ─────────────────────────────────

    @RestController
    static class Guarded {
        @GetMapping("/g1")
        @PreAuthorize("hasRole('ADMIN')")
        public String preAuthorize() {
            return "g1";
        }

        @GetMapping("/g2")
        @PermitAll
        public String permitAll() {
            return "g2";
        }

        @GetMapping("/g3")
        @DenyAll
        public String denyAll() {
            return "g3";
        }
    }

    @RestController
    @PreAuthorize("isAuthenticated()")
    static class GuardedOnClass {
        @GetMapping("/c1")
        public String inherited() {
            return "c1";
        }
    }

    @RestController
    static class Unguarded {
        @GetMapping("/u1")
        public String forgot() {
            return "u1";
        }

        @GetMapping("/u2")
        @PreAuthorize("hasRole('USER')")
        public String ok() {
            return "u2";
        }
    }

    private static RequestMappingHandlerMapping mappingOf(Class<?>... controllers) {
        StaticWebApplicationContext context = new StaticWebApplicationContext();
        context.setServletContext(new MockServletContext());
        for (Class<?> controller : controllers) {
            context.registerBean(controller);
        }
        context.refresh();
        RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping();
        mapping.setApplicationContext(context);
        mapping.afterPropertiesSet();
        return mapping;
    }

    @Test
    void annotatedMethodsAndAnnotatedClasses_pass() {
        RequestMappingHandlerMapping mapping = mappingOf(Guarded.class, GuardedOnClass.class);
        assertThat(mapping.getHandlerMethods()).hasSize(4);
        assertThatCode(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void methodWithoutAnnotation_fails_andNamesOnlyTheGuiltyMethod() {
        RequestMappingHandlerMapping mapping = mappingOf(Guarded.class, Unguarded.class);
        assertThatThrownBy(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of()))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("Unguarded#forgot")
                .hasMessageNotContaining("Unguarded#ok")
                .hasMessageNotContaining("Guarded#preAuthorize");
    }

    @Test
    void exclusion_bySimpleName_andByQualifiedName_isHonoured() {
        RequestMappingHandlerMapping mapping = mappingOf(Unguarded.class);
        assertThatCode(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of("Unguarded#forgot")))
                .doesNotThrowAnyException();
        assertThatCode(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping,
                Set.of(Unguarded.class.getName() + "#forgot"))).doesNotThrowAnyException();
        // исключение другого метода не помогает
        assertThatThrownBy(() -> SecurityCoverage.assertAllHandlersAnnotated(mapping, Set.of("Unguarded#ok")))
                .isInstanceOf(AssertionError.class);
    }
}

