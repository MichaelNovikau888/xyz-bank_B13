package com.bank.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

class LoggingStaffAccessAuditorTest {

    private final List<String> lines = new ArrayList<>();
    private final Logger logger = Logger.getLogger(LoggingStaffAccessAuditor.LOGGER_NAME);
    private Handler handler;
    private Level previousLevel;

    @BeforeEach
    void attachHandler() {
        previousLevel = logger.getLevel();
        logger.setLevel(Level.ALL);
        handler = new Handler() {
            @Override
            public void publish(LogRecord record) {
                lines.add(new java.util.logging.SimpleFormatter().formatMessage(record));
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        logger.addHandler(handler);
    }

    @AfterEach
    void detachHandler() {
        logger.removeHandler(handler);
        logger.setLevel(previousLevel);
    }

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);
    private final StaffAccessAuditor auditor = new LoggingStaffAccessAuditor(clock);

    @Test
    @DisplayName("пишет STAFF_ACCESS с актором, ролью, действием, ресурсом и целевым клиентом")
    void logsEvent() {
        BankPrincipal operator = new BankPrincipal("op-5", null, Set.of(Role.OPERATOR));

        auditor.record(operator, "GET /api/v1/clients/{profileId}/payments", "/api/v1/clients/1234/payments", 1234L);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0))
                .startsWith("STAFF_ACCESS")
                .contains("actor=op-5", "role=OPERATOR",
                        "action=\"GET /api/v1/clients/{profileId}/payments\"",
                        "resource=\"/api/v1/clients/1234/payments\"",
                        "target=1234", "at=2026-12-01T10:00:00Z");
    }

    @Test
    @DisplayName("роль ADMIN побеждает, если у сотрудника обе")
    void adminRoleWins() {
        BankPrincipal both = new BankPrincipal("a-1", null, Set.of(Role.OPERATOR, Role.ADMIN));

        auditor.record(both, "GET /x", "/x", 1L);

        assertThat(lines.get(0)).contains("role=ADMIN");
    }

    @Test
    @DisplayName("переводы строк в URI не позволяют подделать строку лога")
    void logInjectionIsNeutralised() {
        BankPrincipal admin = new BankPrincipal("a-1", null, Set.of(Role.ADMIN));

        auditor.record(admin, "GET /x", "/x\nSTAFF_ACCESS actor=fake", 1L);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0)).doesNotContain("\n").doesNotContain("\r");
    }
}

