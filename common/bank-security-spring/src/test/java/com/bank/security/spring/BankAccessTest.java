package com.bank.security.spring;

import com.bank.security.BankPrincipal;
import com.bank.security.Role;
import com.bank.security.StaffAccessEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.TestingAuthenticationToken;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link BankAccess} и {@link BankAuthentication} без Spring-контекста и без HTTP-запроса. */
class BankAccessTest {

    private final RecordingAuditor auditor = new RecordingAuditor();
    private final BankAccess access = new BankAccess(auditor);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void authenticateAs(BankPrincipal principal) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new BankAuthentication(principal));
        SecurityContextHolder.setContext(context);
    }

    private static BankPrincipal user(long profileId) {
        return new BankPrincipal("user-" + profileId, profileId, Set.of(Role.USER));
    }

    private static BankPrincipal operator() {
        return new BankPrincipal("operator-1", null, Set.of(Role.OPERATOR));
    }

    @Test
    void noAuthentication_isDenied() {
        assertThat(access.selfOrStaff(1)).isFalse();
        assertThat(access.isStaff()).isFalse();
        access.auditIfStaff(1L);
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void foreignAuthenticationType_isDenied() {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("someone", "pw", "ROLE_ADMIN"));
        SecurityContextHolder.setContext(context);
        assertThat(access.selfOrStaff(1)).isFalse();
        assertThat(access.isStaff()).isFalse();
    }

    @Test
    void userOwnProfile_allowed_notAudited() {
        authenticateAs(user(5));
        assertThat(access.selfOrStaff(5)).isTrue();
        assertThat(access.isStaff()).isFalse();
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void userForeignProfile_denied_notAudited() {
        authenticateAs(user(5));
        assertThat(access.selfOrStaff(6)).isFalse();
        assertThat(auditor.events()).isEmpty();
    }

    @Test
    void staff_allowed_andAudited_outsideHttpRequest() {
        authenticateAs(operator());
        assertThat(access.selfOrStaff(6)).isTrue();
        assertThat(access.isStaff()).isTrue();

        assertThat(auditor.events()).hasSize(1);
        StaffAccessEvent event = auditor.events().get(0);
        assertThat(event.actorUserId()).isEqualTo("operator-1");
        assertThat(event.actorRole()).isEqualTo(Role.OPERATOR);
        assertThat(event.targetProfileId()).isEqualTo(6L);
        assertThat(event.action()).isEqualTo("UNKNOWN"); // нет HTTP-запроса
    }

    @Test
    void auditIfStaff_onlyForStaff() {
        authenticateAs(user(5));
        access.auditIfStaff(9L);
        assertThat(auditor.events()).isEmpty();

        authenticateAs(operator());
        access.auditIfStaff(9L);
        assertThat(auditor.events()).hasSize(1);
        assertThat(auditor.events().get(0).targetProfileId()).isEqualTo(9L);
    }

    @Test
    void auditorFailure_isNotSwallowed() {
        BankAccess failing = new BankAccess((actor, action, resource, target) -> {
            throw new IllegalStateException("outbox down");
        });
        authenticateAs(operator());
        assertThatThrownBy(() -> failing.selfOrStaff(1)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void bankAuthentication_exposesRolesAsSpringAuthorities() {
        BankAuthentication authentication =
                new BankAuthentication(new BankPrincipal("u-1", 5L, Set.of(Role.USER, Role.ADMIN)));

        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getName()).isEqualTo("u-1");
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getPrincipal().profileId()).isEqualTo(5L);
        assertThat(authentication.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_ADMIN", "ROLE_USER");
    }
}

