package com.bank.security.spring;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicPathsTest {

    private static MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path); // как при DispatcherServlet, смонтированном на "/"
        return request;
    }

    private static PublicPaths defaults(String... configured) {
        return PublicPaths.of(List.of(configured), "/actuator");
    }

    @Test
    void builtInPaths_areOpenForAnyMethod() {
        PublicPaths paths = defaults();
        for (String path : List.of("/error", "/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui/index.html",
                "/swagger-ui.html", "/actuator/health", "/actuator/health/liveness", "/actuator/info",
                "/actuator/prometheus")) {
            assertThat(paths.matches(request("GET", path))).as(path).isTrue();
        }
        assertThat(paths.matches(request("POST", "/error"))).isTrue();
    }

    @Test
    void everythingElse_isNotPublic() {
        PublicPaths paths = defaults();
        for (String path : List.of("/actuator/env", "/actuator/heapdump", "/api/v1/payments",
                "/api/v1/clients/1/payments", "/")) {
            assertThat(paths.matches(request("GET", path))).as(path).isFalse();
        }
    }

    @Test
    void configuredEntry_withoutMethod_isOpenForAnyMethod() {
        PublicPaths paths = defaults("/api/v1/auth/login", "/api/v1/auth/register");
        assertThat(paths.matches(request("POST", "/api/v1/auth/login"))).isTrue();
        assertThat(paths.matches(request("GET", "/api/v1/auth/login"))).isTrue();
        assertThat(paths.matches(request("POST", "/api/v1/auth/register"))).isTrue();
        assertThat(paths.matches(request("GET", "/api/v1/auth/me"))).isFalse();
    }

    @Test
    void configuredEntry_withMethod_isOpenOnlyForThatMethod() {
        PublicPaths paths = defaults("get:/api/v1/public-info/**");
        assertThat(paths.matches(request("GET", "/api/v1/public-info/rates"))).isTrue();
        assertThat(paths.matches(request("POST", "/api/v1/public-info/rates"))).isFalse();
    }

    @Test
    void blankEntries_areIgnored() {
        PublicPaths paths = defaults("", "  ", "/a");
        assertThat(paths.matches(request("GET", "/a"))).isTrue();
    }

    @Test
    void colonInsidePattern_isNotTreatedAsMethodSeparator() {
        PublicPaths paths = defaults("/orders/{id:[0-9]+}");
        assertThat(paths.matches(request("GET", "/orders/15"))).isTrue();
        assertThat(paths.matches(request("GET", "/orders/abc"))).isFalse();
    }

    @Test
    void actuatorBasePath_isTakenFromConfiguration() {
        PublicPaths custom = PublicPaths.of(List.of(), "/management/");
        assertThat(custom.matches(request("GET", "/management/health"))).isTrue();
        assertThat(custom.matches(request("GET", "/actuator/health"))).isFalse();

        PublicPaths root = PublicPaths.of(List.of(), "/");
        assertThat(root.matches(request("GET", "/health"))).isTrue();
        assertThat(root.matches(request("GET", "/env"))).isFalse();

        PublicPaths unset = PublicPaths.of(List.of(), null);
        assertThat(unset.matches(request("GET", "/actuator/health"))).isTrue();
    }

    @Test
    void invalidEntries_failFast() {
        assertThatThrownBy(() -> defaults("/**")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> defaults("GET:/**")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> defaults("FOO:/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> defaults("api/x")).isInstanceOf(IllegalArgumentException.class);
    }
}

