package com.bank.security.quarkus;

import com.bank.security.AccessDeniedException;
import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.UnauthorizedException;
import com.bank.security.testing.TestTokens;
import jakarta.ws.rs.container.ContainerRequestContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Фильтр без запуска Quarkus: на заглушках {@code ContainerRequestContext}, токены — только {@link TestTokens}. */
class BankJwtFilterTest {

    private static final String PROTECTED = "/api/v1/clients/7/payments";

    private CurrentPrincipal current;
    private BankJwtFilter filter;

    @BeforeEach
    void setUp() {
        current = new CurrentPrincipal();
        PublicPaths publicPaths = PublicPaths.of(List.of("GET:/api/v1/public-info/**", "/api/v1/auth/login"));
        filter = new BankJwtFilter(TestTokens.verifier(), publicPaths, current);
        filter.resourceInfo = Fakes.resource(SampleResource.class, "payments");
    }

    private void run(String method, String path, String authorization) {
        ContainerRequestContext request = Fakes.request(method, path, authorization);
        filter.filter(request);
    }

    private void assertUnauthorized(String method, String path, String authorization) {
        assertThatThrownBy(() -> run(method, path, authorization)).isInstanceOf(UnauthorizedException.class);
        assertThat(current.principal()).isNull();
    }

    // ── обычный путь: запрет по умолчанию ───────────────────────────────────

    @Test
    void noToken_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, null);
    }

    @Test
    void emptyHeader_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, "");
        assertUnauthorized("GET", PROTECTED, "Bearer ");
    }

    @Test
    void expiredToken_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, TestTokens.bearer(TestTokens.expired(Role.USER)));
        assertUnauthorized("GET", PROTECTED, TestTokens.bearer(TestTokens.expired(Role.ADMIN)));
    }

    @Test
    void tokenSignedWithOtherSecret_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.USER)));
        assertUnauthorized("GET", PROTECTED, TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)));
    }

    @Test
    void garbageToken_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, "Bearer not.a.jwt");
        assertUnauthorized("GET", PROTECTED, "Bearer garbage");
    }

    @Test
    void otherAuthorizationScheme_protectedPath_is401() {
        assertUnauthorized("GET", PROTECTED, "Basic dXNlcjpwYXNz");
        assertUnauthorized("GET", PROTECTED, TestTokens.user(7)); // токен без слова Bearer
    }

    @Test
    void rejectionMessageIsTheSameForEveryCause_andHasNoToken() {
        String expired = TestTokens.expired(Role.USER);
        String foreign = TestTokens.signedWithOtherSecret(Role.USER);
        String garbage = "garbage";

        String expiredMessage = rejectionMessage(expired);
        String foreignMessage = rejectionMessage(foreign);
        String garbageMessage = rejectionMessage(garbage);

        // причина (срок, подпись, мусор) наружу не различима
        assertThat(foreignMessage).isEqualTo(expiredMessage);
        assertThat(garbageMessage).isEqualTo(expiredMessage);
        assertThat(expiredMessage).doesNotContain(expired, foreign, garbage);
    }

    private String rejectionMessage(String token) {
        try {
            run("GET", PROTECTED, TestTokens.bearer(token));
        } catch (UnauthorizedException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected UnauthorizedException");
    }

    @Test
    void validUserToken_protectedPath_putsPrincipalInContext() {
        run("GET", PROTECTED, TestTokens.bearer(TestTokens.user(7)));

        BankPrincipal principal = current.principal();
        assertThat(principal).isNotNull();
        assertThat(principal.userId()).isEqualTo("user-7");
        assertThat(principal.profileId()).isEqualTo(7L);
        assertThat(principal.roles()).isEqualTo(Set.of(Role.USER));
    }

    @Test
    void validStaffTokens_protectedPath_putPrincipalInContext() {
        run("GET", PROTECTED, TestTokens.bearer(TestTokens.operator()));
        assertThat(current.principal().hasRole(Role.OPERATOR)).isTrue();
        assertThat(current.principal().profileId()).isNull();
        assertThat(current.principal().userId()).startsWith("operator-");

        run("GET", PROTECTED, TestTokens.bearer(TestTokens.admin()));
        assertThat(current.principal().hasRole(Role.ADMIN)).isTrue();
    }

    @Test
    void bearerSchemeIsCaseInsensitive() {
        run("GET", PROTECTED, "bearer " + TestTokens.user(7));
        assertThat(current.principal()).isNotNull();
    }

    @Test
    void validToken_rememberedActionIsTemplateAndResourceIsActualUri() {
        run("GET", PROTECTED, TestTokens.bearer(TestTokens.operator()));

        assertThat(current.action()).isEqualTo("GET /api/v1/clients/{profileId}/payments");
        assertThat(current.resource()).isEqualTo(PROTECTED);
    }

    // ── публичные пути ──────────────────────────────────────────────────────

    @Test
    void publicPath_withoutToken_passesAnonymously() {
        run("POST", "/api/v1/auth/login", null);
        assertThat(current.principal()).isNull();
        run("GET", "/api/v1/public-info/rates", null);
        assertThat(current.principal()).isNull();
    }

    @Test
    void defaultPublicPath_withoutToken_passes() {
        BankJwtFilter withDefaults = new BankJwtFilter(TestTokens.verifier(), PublicPaths.of(null), current);

        withDefaults.filter(Fakes.request("GET", "/q/health", null));

        assertThat(current.principal()).isNull();
    }

    @Test
    void configuredList_replacesDefault_soQPathNeedsToken() {
        assertUnauthorized("GET", "/q/health", null);
    }

    @Test
    void publicPath_withExpiredToken_isNotBlocked() {
        run("POST", "/api/v1/auth/login", TestTokens.bearer(TestTokens.expired(Role.USER)));
        assertThat(current.principal()).isNull();
    }

    @Test
    void publicPath_withForeignOrBrokenToken_isNotBlocked() {
        run("POST", "/api/v1/auth/login", TestTokens.bearer(TestTokens.signedWithOtherSecret(Role.ADMIN)));
        assertThat(current.principal()).isNull();
        run("POST", "/api/v1/auth/login", "Bearer garbage");
        assertThat(current.principal()).isNull();
    }

    @Test
    void publicPath_withValidToken_putsPrincipalInContext() {
        run("GET", "/api/v1/public-info/rates", TestTokens.bearer(TestTokens.user(7)));
        assertThat(current.principal()).isNotNull();
        assertThat(current.principal().profileId()).isEqualTo(7L);
    }

    @Test
    void methodSpecificPublicPath_otherMethodWithoutToken_is401() {
        run("GET", "/api/v1/public-info/rates", null); // GET публичен
        assertUnauthorized("POST", "/api/v1/public-info/rates", null);
        assertUnauthorized("PUT", "/api/v1/public-info/rates", null);
        assertUnauthorized("DELETE", "/api/v1/public-info/rates", null);
    }

    @Test
    void methodSpecificPublicPath_otherMethodWithBadToken_is401() {
        assertUnauthorized("POST", "/api/v1/public-info/rates", TestTokens.bearer(TestTokens.expired(Role.ADMIN)));
    }

    @Test
    void methodSpecificPublicPath_userTokenOnProtectedMethod_reachesResourceForA403() {
        // фильтр пропускает (токен валиден), а отказ по роли — дело BankAccess: USER получит 403, не 401
        run("POST", "/api/v1/public-info/rates", TestTokens.bearer(TestTokens.user(7)));
        assertThat(current.principal()).isNotNull();
        assertThat(current.principal().hasRole(Role.USER)).isTrue();
    }

    @Test
    void publicPath_validUserToken_adminOnlyCheckInResourceGives403() {
        BankAccess access = new BankAccess(current, new RecordingAuditor());

        run("GET", "/api/v1/public-info/rates", TestTokens.bearer(TestTokens.user(7)));

        assertThatThrownBy(access::requireAdmin).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(access::requireStaff).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void publicPath_validAdminToken_adminOnlyCheckPasses() {
        BankAccess access = new BankAccess(current, new RecordingAuditor());

        run("GET", "/api/v1/public-info/rates", TestTokens.bearer(TestTokens.admin()));

        access.requireAdmin();
    }

    @Test
    void publicPath_anonymous_adminOnlyCheckInResourceGives401NotForbidden() {
        BankAccess access = new BankAccess(current, new RecordingAuditor());

        run("GET", "/api/v1/public-info/rates", null);
        assertThatThrownBy(access::requireAdmin).isInstanceOf(UnauthorizedException.class);

        run("POST", "/api/v1/auth/login", TestTokens.bearer(TestTokens.expired(Role.ADMIN)));
        assertThatThrownBy(access::requireAdmin).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void nonCanonicalPathNeverCountsAsPublic() {
        assertUnauthorized("GET", "/api/v1/public-info/../admin", null);
        assertUnauthorized("GET", "/api/v1/public-info//x", null);
        assertUnauthorized("GET", "/api/v1/public-info/x;jsessionid=1", null);
        assertUnauthorized("GET", "/q/../api/v1/clients/7/payments", null);
    }

    @Test
    void unknownResourceInfo_fallsBackToActualPathInAudit() {
        filter.resourceInfo = null;
        run("GET", PROTECTED, TestTokens.bearer(TestTokens.operator()));

        assertThat(current.action()).isEqualTo("GET " + PROTECTED);
    }
}

