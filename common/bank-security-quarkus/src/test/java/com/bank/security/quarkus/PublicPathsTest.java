package com.bank.security.quarkus;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicPathsTest {

    private static PublicPaths of(String... entries) {
        return PublicPaths.of(Arrays.asList(entries));
    }

    @Test
    void notConfigured_defaultIsQPath() {
        PublicPaths paths = PublicPaths.of(null);
        assertThat(paths.matches("GET", "/q/health")).isTrue();
        assertThat(paths.matches("GET", "/q/openapi")).isTrue();
        assertThat(paths.matches("GET", "/q")).isTrue();
        assertThat(paths.matches("GET", "/api/v1/anything")).isFalse();
        assertThat(paths.matches("GET", "/")).isFalse();
        assertThat(paths.patterns()).containsExactly("/q/**");
    }

    @Test
    void emptyOrBlankConfiguration_isTheSameAsNotConfigured() {
        assertThat(PublicPaths.of(List.of()).patterns()).containsExactly("/q/**");
        assertThat(PublicPaths.of(Arrays.asList(null, "", "  ")).patterns()).containsExactly("/q/**");
    }

    @Test
    void configuredEntriesReplaceTheDefault() {
        PublicPaths paths = of("/api/v1/auth/login");
        assertThat(paths.matches("POST", "/api/v1/auth/login")).isTrue();
        assertThat(paths.matches("GET", "/q/health")).isFalse();
        assertThat(paths.patterns()).containsExactly("/api/v1/auth/login");
    }

    @Test
    void defaultCanBeKeptExplicitlyAlongsideOwnEntries() {
        PublicPaths paths = of("/q/**", "/api/v1/auth/login");
        assertThat(paths.matches("GET", "/q/health")).isTrue();
        assertThat(paths.matches("POST", "/api/v1/auth/login")).isTrue();
    }

    @Test
    void entryWithoutMethodMatchesAnyMethod() {
        PublicPaths paths = of("/api/v1/auth/login");
        assertThat(paths.matches("POST", "/api/v1/auth/login")).isTrue();
        assertThat(paths.matches("GET", "/api/v1/auth/login")).isTrue();
        assertThat(paths.matches("DELETE", "/api/v1/auth/login")).isTrue();
    }

    @Test
    void entryWithMethodMatchesOnlyThatMethod() {
        PublicPaths paths = of("GET:/api/v1/public-info/**");
        assertThat(paths.matches("GET", "/api/v1/public-info/rates")).isTrue();
        assertThat(paths.matches("get", "/api/v1/public-info/rates")).isTrue();
        assertThat(paths.matches("POST", "/api/v1/public-info/rates")).isFalse();
        assertThat(paths.matches("PUT", "/api/v1/public-info/rates")).isFalse();
        assertThat(paths.matches("DELETE", "/api/v1/public-info/rates")).isFalse();
        assertThat(paths.matches(null, "/api/v1/public-info/rates")).isFalse();
    }

    @Test
    void doubleStarMatchesZeroOrMoreSegments() {
        PublicPaths paths = of("/docs/**");
        assertThat(paths.matches("GET", "/docs")).isTrue();
        assertThat(paths.matches("GET", "/docs/")).isTrue();
        assertThat(paths.matches("GET", "/docs/a")).isTrue();
        assertThat(paths.matches("GET", "/docs/a/b/c")).isTrue();
        assertThat(paths.matches("GET", "/documents")).isFalse();
        assertThat(paths.matches("GET", "/other/docs")).isFalse();
    }

    @Test
    void singleStarStaysInsideOneSegment() {
        PublicPaths paths = of("/files/*/meta");
        assertThat(paths.matches("GET", "/files/a/meta")).isTrue();
        assertThat(paths.matches("GET", "/files/a/b/meta")).isFalse();
        assertThat(paths.matches("GET", "/files/meta")).isFalse();
        PublicPaths prefix = of("/v*/status");
        assertThat(prefix.matches("GET", "/v1/status")).isTrue();
        assertThat(prefix.matches("GET", "/x1/status")).isFalse();
    }

    @Test
    void questionMarkMatchesExactlyOneCharacter() {
        PublicPaths paths = of("/v?/status");
        assertThat(paths.matches("GET", "/v1/status")).isTrue();
        assertThat(paths.matches("GET", "/v10/status")).isFalse();
        assertThat(paths.matches("GET", "/v/status")).isFalse();
    }

    @Test
    void pathVariablesMatchOneSegment() {
        PublicPaths paths = of("GET:/api/v1/banks/{code}/branches", "/orders/{id:\\d+}");
        assertThat(paths.matches("GET", "/api/v1/banks/EE/branches")).isTrue();
        assertThat(paths.matches("GET", "/api/v1/banks/EE/x/branches")).isFalse();
        assertThat(paths.matches("GET", "/orders/123")).isTrue();
        assertThat(paths.matches("GET", "/orders/abc")).isFalse();
    }

    @Test
    void regexQuantifierBracesInsideVariableAreSupported() {
        PublicPaths paths = of("/codes/{code:[A-Z]{3}}");
        assertThat(paths.matches("GET", "/codes/EUR")).isTrue();
        assertThat(paths.matches("GET", "/codes/EURO")).isFalse();
    }

    @Test
    void exactPatternDoesNotMatchLongerPath() {
        PublicPaths paths = of("/api/v1/auth/login");
        assertThat(paths.matches("POST", "/api/v1/auth/login/extra")).isFalse();
        assertThat(paths.matches("POST", "/api/v1/auth")).isFalse();
    }

    @Test
    void oneTrailingSlashIsIgnoredLikeTheRouterDoes() {
        PublicPaths paths = of("/api/v1/auth/login");
        assertThat(paths.matches("POST", "/api/v1/auth/login/")).isTrue();
    }

    @Test
    void matchingIsCaseSensitive() {
        PublicPaths paths = of("/api/v1/auth/login");
        assertThat(paths.matches("POST", "/API/v1/auth/login")).isFalse();
    }

    @Test
    void rootPatternMatchesOnlyRoot() {
        PublicPaths paths = of("GET:/");
        assertThat(paths.matches("GET", "/")).isTrue();
        assertThat(paths.matches("GET", "/x")).isFalse();
    }

    @Test
    void nonCanonicalPathIsNeverPublic() {
        PublicPaths paths = of("/public/**");
        assertThat(paths.matches("GET", "/public/a")).isTrue();
        assertThat(paths.matches("GET", "/public/../admin")).isFalse();
        assertThat(paths.matches("GET", "/public/./a")).isFalse();
        assertThat(paths.matches("GET", "/public//a")).isFalse();
        assertThat(paths.matches("GET", "//public/a")).isFalse();
        assertThat(paths.matches("GET", "/public/a;x=1")).isFalse();
        assertThat(paths.matches("GET", "/public/a%2e%2e/admin")).isFalse();
        assertThat(paths.matches("GET", "/public\\..\\admin")).isFalse();
        assertThat(paths.matches("GET", "/public/a\nb")).isFalse();
        assertThat(paths.matches("GET", "public/a")).isFalse();
        assertThat(paths.matches("GET", "")).isFalse();
        assertThat(paths.matches("GET", null)).isFalse();
    }

    @Test
    void blankAndNullEntriesAreSkipped() {
        PublicPaths paths = PublicPaths.of(Arrays.asList(null, "", "  ", " /a "));
        assertThat(paths.matches("GET", "/a")).isTrue();
        assertThat(paths.patterns()).containsExactly("/a");
    }

    @Test
    void wildcardOnlyPatternIsRejected() {
        assertThatThrownBy(() -> of("/**")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("GET:/**")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("/**/**")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedEntriesAreRejected() {
        assertThatThrownBy(() -> of("api/v1/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("FETCH:/x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("/a//b")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("/a/{id")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> of("/a/{id:[}")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void patternsAreUnmodifiable() {
        List<String> patterns = of("/a").patterns();
        assertThatThrownBy(() -> patterns.add("/b")).isInstanceOf(UnsupportedOperationException.class);
    }
}

