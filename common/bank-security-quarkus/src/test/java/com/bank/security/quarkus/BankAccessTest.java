package com.bank.security.quarkus;

import com.bank.security.AccessDeniedException;
import com.bank.security.AccessKind;
import com.bank.security.BankPrincipal;
import com.bank.security.UnauthorizedException;
import com.bank.security.testing.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Роль × свой/чужой профиль; аудит только для staff; fail-closed при ошибке аудита. */
class BankAccessTest {

    private static final String ACTION = "GET /api/v1/clients/{profileId}/payments";
    private static final String RESOURCE = "/api/v1/clients/7/payments";

    private CurrentPrincipal current;
    private RecordingAuditor auditor;
    private BankAccess access;

    @BeforeEach
    void setUp() {
        current = new CurrentPrincipal();
        auditor = new RecordingAuditor();
        access = new BankAccess(current, auditor);
    }

    /** Субъект восстанавливается из настоящего токена, как это делает фильтр. */
    private BankPrincipal login(String token) {
        BankPrincipal principal = TestTokens.verifier().verify(TestTokens.bearer(token));
        current.attach(principal, ACTION, RESOURCE);
        return principal;
    }

    // ── requireSelfOrStaff ──────────────────────────────────────────────────

    @Test
    void user_ownProfile_isSelf_andNotAudited() {
        login(TestTokens.user(7));

        assertThat(access.requireSelfOrStaff(7)).isEqualTo(AccessKind.SELF);
        assertThat(auditor.calls).isEmpty();
    }

    @Test
    void user_foreignProfile_isDenied_andNotAudited() {
        login(TestTokens.user(7));

        assertThatThrownBy(() -> access.requireSelfOrStaff(8)).isInstanceOf(AccessDeniedException.class);
        assertThat(auditor.calls).isEmpty();
    }

    @Test
    void operator_anyProfile_isStaff_andAudited() {
        BankPrincipal operator = login(TestTokens.operator());

        assertThat(access.requireSelfOrStaff(7)).isEqualTo(AccessKind.STAFF);

        assertThat(auditor.calls).hasSize(1);
        RecordingAuditor.Call call = auditor.calls.get(0);
        assertThat(call.actor()).isEqualTo(operator);
        assertThat(call.action()).isEqualTo(ACTION);
        assertThat(call.resource()).isEqualTo(RESOURCE);
        assertThat(call.targetProfileId()).isEqualTo(7L);
    }

    @Test
    void admin_anyProfile_isStaff_andAudited() {
        BankPrincipal admin = login(TestTokens.admin());

        assertThat(access.requireSelfOrStaff(42)).isEqualTo(AccessKind.STAFF);

        assertThat(auditor.calls).hasSize(1);
        assertThat(auditor.calls.get(0).actor()).isEqualTo(admin);
        assertThat(auditor.calls.get(0).targetProfileId()).isEqualTo(42L);
    }

    @Test
    void noPrincipal_is401NotForbidden_andNotAudited() {
        assertThatThrownBy(() -> access.requireSelfOrStaff(7)).isInstanceOf(UnauthorizedException.class);
        assertThat(auditor.calls).isEmpty();
    }

    // ── auditIfStaff ────────────────────────────────────────────────────────

    @Test
    void auditIfStaff_forStaff_writesAudit() {
        login(TestTokens.operator());

        access.auditIfStaff(7L);

        assertThat(auditor.calls).hasSize(1);
        assertThat(auditor.calls.get(0).targetProfileId()).isEqualTo(7L);
        assertThat(auditor.calls.get(0).action()).isEqualTo(ACTION);
    }

    @Test
    void auditIfStaff_forUser_doesNothing() {
        login(TestTokens.user(7));

        access.auditIfStaff(7L);

        assertThat(auditor.calls).isEmpty();
    }

    @Test
    void auditIfStaff_anonymous_is401() {
        assertThatThrownBy(() -> access.auditIfStaff(7L)).isInstanceOf(UnauthorizedException.class);

        assertThat(auditor.calls).isEmpty();
    }

    // ── requireStaff / requireAdmin ─────────────────────────────────────────

    @Test
    void requireStaff_byRole() {
        login(TestTokens.operator());
        access.requireStaff();
        login(TestTokens.admin());
        access.requireStaff();

        login(TestTokens.user(7));
        assertThatThrownBy(() -> access.requireStaff()).isInstanceOf(AccessDeniedException.class);
        assertThat(auditor.calls).isEmpty();
    }

    @Test
    void requireStaff_anonymous_is401() {
        assertThatThrownBy(() -> access.requireStaff()).isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void requireAdmin_byRole() {
        login(TestTokens.admin());
        access.requireAdmin();

        login(TestTokens.operator());
        assertThatThrownBy(() -> access.requireAdmin()).isInstanceOf(AccessDeniedException.class);
        login(TestTokens.user(7));
        assertThatThrownBy(() -> access.requireAdmin()).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void requireAdmin_anonymous_is401() {
        assertThatThrownBy(() -> access.requireAdmin()).isInstanceOf(UnauthorizedException.class);
    }

    // ── fail-closed ─────────────────────────────────────────────────────────

    @Test
    void auditorFailure_meansNoAccess_viaIllegalState() {
        login(TestTokens.operator());
        auditor.failure = new IllegalArgumentException("outbox is down");

        assertThatThrownBy(() -> access.requireSelfOrStaff(7))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> access.auditIfStaff(7L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void auditorIllegalState_isPassedThroughUnchanged() {
        login(TestTokens.admin());
        IllegalStateException failure = new IllegalStateException("outbox is down");
        auditor.failure = failure;

        assertThatThrownBy(() -> access.requireSelfOrStaff(7)).isSameAs(failure);
    }

    @Test
    void auditorFailure_doesNotAffectUser() {
        login(TestTokens.user(7));
        auditor.failure = new IllegalStateException("outbox is down");

        assertThat(access.requireSelfOrStaff(7)).isEqualTo(AccessKind.SELF);
    }

    // ── аудитор по умолчанию и замена ───────────────────────────────────────

    @Test
    void serviceBean_replacesDefaultAuditor() {
        BankAccess withBean = new BankAccess(current, Fakes.auditors(auditor));
        login(TestTokens.operator());

        withBean.requireSelfOrStaff(7);

        assertThat(auditor.calls).hasSize(1);
    }

    @Test
    void withoutServiceBean_loggingAuditorIsUsed() {
        BankAccess withDefault = new BankAccess(current, Fakes.auditors(null));
        String token = TestTokens.operator();
        login(token);
        Logger logger = Logger.getLogger("com.bank.security.StaffAccess");
        List<String> messages = new ArrayList<>();
        SimpleFormatter formatter = new SimpleFormatter();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                messages.add(formatter.formatMessage(record));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Level previous = logger.getLevel();
        logger.setLevel(Level.INFO);
        logger.addHandler(handler);
        try {
            assertThat(withDefault.requireSelfOrStaff(7)).isEqualTo(AccessKind.STAFF);
        } finally {
            logger.removeHandler(handler);
            logger.setLevel(previous);
        }

        String logged = String.join(" ", messages);
        assertThat(logged).contains("STAFF_ACCESS");
        assertThat(logged).contains(ACTION);
        assertThat(logged).doesNotContain(token, "eyJ"); // токен в аудит не попадает
        assertThat(logged.toLowerCase()).doesNotContain("password", "hash", "secret");
    }
}

