package com.bank.security.spring;

import com.bank.security.Role;
import com.bank.security.StaffAccessEvent;
import com.bank.security.testing.TestTokens;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Приёмка B2 через всю цепочку фильтров и настоящие токены ({@link TestTokens}, выпускает настоящий JwtIssuer).
 * {@code @WithMockUser} не используется: он обошёл бы проверку токена.
 */
@SpringBootTest(classes = TestApp.class, properties = {
        "bank.security.jwt.secret=" + TestTokens.TEST_SECRET_BASE64,
        "bank.security.jwt.issuer=" + TestTokens.TEST_ISSUER,
        "bank.security.jwt.audience=" + TestTokens.TEST_AUDIENCE,
        "bank.security.public-paths=/api/v1/open/**,GET:/api/v1/public-info/**"
})
@AutoConfigureMockMvc
class BankSecurityMockMvcTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    RecordingAuditor auditor;
    @Autowired
    ApplicationContext context;

    @BeforeEach
    void clearAudit() {
        auditor.clear();
    }

    private static String bearer(String token) {
        return TestTokens.bearer(token);
    }

    // ── 401 / 403 ───────────────────────────────────────────────────────────

    @Test
    void noToken_401_withJsonBody() throws Exception {
        mvc.perform(get("/api/v1/demo/admin"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void garbageToken_401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin").header(HttpHeaders.AUTHORIZATION, "Bearer garbage.token.value"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void emptyBearer_401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin").header(HttpHeaders.AUTHORIZATION, "Bearer "))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void expiredToken_401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin")
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.expired(Role.ADMIN))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void tokenSignedWithOtherSecret_401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin")
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.signedWithOtherSecret(Role.ADMIN))))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userOnAdminEndpoint_403_withJsonBody() throws Exception {
        mvc.perform(get("/api/v1/demo/admin").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(1))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.timestamp").isNotEmpty());
    }

    @Test
    void adminOnAdminEndpoint_200() throws Exception {
        mvc.perform(get("/api/v1/demo/admin").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value("admin"));
    }

    @Test
    void unknownPath_isDeniedByDefault() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/does-not-exist").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isNotFound());
    }

    @Test
    void nonBearerScheme_isIgnored_andProtectedPathGives401() throws Exception {
        mvc.perform(get("/api/v1/demo/admin").header(HttpHeaders.AUTHORIZATION, "Basic YWRtaW46YWRtaW4="))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csrfIsOff_postWithTokenNeedsNoCsrfToken() throws Exception {
        mvc.perform(post("/api/v1/public-info/5").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value("5"));
    }

    @Test
    void exceptionFromController_isNotMaskedAs401() {
        // chain.doFilter вызывается вне try/catch: 500 остаётся 500 (здесь MockMvc пробрасывает его как ServletException)
        assertThatThrownBy(() -> mvc.perform(get("/api/v1/demo/boom")
                .header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(1)))))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    // ── публичные пути ──────────────────────────────────────────────────────

    @Test
    void publicPath_withoutToken_200() throws Exception {
        mvc.perform(get("/api/v1/open/ping"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value("ping"))
                // стандартные security-заголовки Spring оставлены
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void publicPath_ignoresBrokenOrExpiredToken() throws Exception {
        mvc.perform(get("/api/v1/open/ping")
                        .header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.expired(Role.USER))))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/open/ping").header(HttpHeaders.AUTHORIZATION, "Bearer garbage"))
                .andExpect(status().isOk());
    }

    @Test
    void publicPathWithMethodSpecificEntry_onlyForThatMethod() throws Exception {
        mvc.perform(get("/api/v1/public-info/1")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/public-info/1")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/public-info/1").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(1))))
                .andExpect(status().isForbidden());
    }

    @Test
    void methodSecurityOnPublicPath_anonymousGets401_userGets403() throws Exception {
        mvc.perform(get("/api/v1/open/guarded")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/open/guarded").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(1))))
                .andExpect(status().isForbidden());
    }

    @Test
    void builtInPublicPaths_actuatorHealth_andApiDocs_withoutToken() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    @Test
    void otherActuatorPaths_stayProtected() throws Exception {
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/env").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isOk());
    }

    @Test
    void errorPath_isAccessibleWithoutToken() throws Exception {
        mvc.perform(get("/error")
                        .accept(MediaType.APPLICATION_JSON)
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 404))
                .andExpect(status().isNotFound());
    }

    // ── принципал ───────────────────────────────────────────────────────────

    @Test
    void authenticationPrincipal_comesFromToken() throws Exception {
        mvc.perform(get("/api/v1/demo/me").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(42))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("user-42"))
                .andExpect(jsonPath("$.profileId").value(42))
                .andExpect(jsonPath("$.roles[0]").value("USER"));
        mvc.perform(get("/api/v1/demo/me").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.operator())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileId").doesNotExist())
                .andExpect(jsonPath("$.roles[0]").value("OPERATOR"));
    }

    // ── selfOrStaff + аудит ─────────────────────────────────────────────────

    @Test
    void selfOrStaff_userOwn_ok_andNotAudited() throws Exception {
        mvc.perform(get("/api/v1/clients/42/data").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(42))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileId").value(42));
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void selfOrStaff_userOther_403_andNotAudited() throws Exception {
        mvc.perform(get("/api/v1/clients/43/data").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(42))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void selfOrStaff_anonymous_401() throws Exception {
        mvc.perform(get("/api/v1/clients/43/data")).andExpect(status().isUnauthorized());
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void selfOrStaff_operator_ok_andAudited() throws Exception {
        mvc.perform(get("/api/v1/clients/43/data").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.operator())))
                .andExpect(status().isOk());

        assertThat(auditor.events()).hasSize(1);
        StaffAccessEvent event = auditor.events().get(0);
        assertThat(event.actorUserId()).isEqualTo("operator-9000");
        assertThat(event.actorRole()).isEqualTo(Role.OPERATOR);
        assertThat(event.action()).isEqualTo("GET /api/v1/clients/{profileId}/data");
        assertThat(event.resource()).isEqualTo("/api/v1/clients/43/data");
        assertThat(event.targetProfileId()).isEqualTo(43L);
    }

    @Test
    void selfOrStaff_admin_ok_andAudited() throws Exception {
        mvc.perform(get("/api/v1/clients/43/data").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.admin())))
                .andExpect(status().isOk());

        assertThat(auditor.events()).hasSize(1);
        assertThat(auditor.events().get(0).actorRole()).isEqualTo(Role.ADMIN);
        assertThat(auditor.events().get(0).targetProfileId()).isEqualTo(43L);
    }

    @Test
    void auditIfStaff_staffAudited_userNot() throws Exception {
        mvc.perform(get("/api/v1/demo/objects/1").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.user(7))))
                .andExpect(status().isOk());
        assertThat(auditor.events()).isEmpty();

        mvc.perform(get("/api/v1/demo/objects/1").header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.operator())))
                .andExpect(status().isOk());
        assertThat(auditor.events()).hasSize(1);
        assertThat(auditor.events().get(0).targetProfileId()).isEqualTo(7L);
        assertThat(auditor.events().get(0).action()).isEqualTo("GET /api/v1/demo/objects/{id}");
    }

    // ── прочее ──────────────────────────────────────────────────────────────

    @Test
    void noGeneratedUser_springBootDefaultUserDetailsServiceIsNotCreated() {
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
    }
}

