package com.bank.security;

import java.time.Clock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Пишет событие в INFO-лог с префиксом {@code STAFF_ACCESS}. Токены и данные клиента в строку не попадают.
 * Использует {@code java.util.logging}, чтобы ядро не зависело от логгера фреймворка
 * (Spring Boot и Quarkus перенаправляют JUL в свою систему логирования).
 */
public class LoggingStaffAccessAuditor implements StaffAccessAuditor {

    static final String LOGGER_NAME = "com.bank.security.StaffAccess";
    private static final Logger LOG = Logger.getLogger(LOGGER_NAME);

    private final Clock clock;

    public LoggingStaffAccessAuditor() {
        this(Clock.systemUTC());
    }

    public LoggingStaffAccessAuditor(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void record(BankPrincipal actor, String action, String resource, Long targetProfileId) {
        StaffAccessEvent e = StaffAccessEvent.of(actor, action, resource, targetProfileId, clock.instant());
        LOG.log(Level.INFO, "STAFF_ACCESS actor={0} role={1} action=\"{2}\" resource=\"{3}\" target={4} at={5}",
                new Object[]{clean(e.actorUserId()), e.actorRole().name(), clean(e.action()), clean(e.resource()),
                        String.valueOf(e.targetProfileId()), e.at().toString()}); // строки: MessageFormat иначе делает «1,234»
    }

    /** URI приходит от клиента: убираем переводы строк и прочие управляющие символы (log injection). */
    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        return value.replaceAll("\\p{Cntrl}", "_");
    }
}

