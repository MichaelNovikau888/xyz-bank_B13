package com.bank.security.quarkus;

import com.bank.security.JwtVerifier;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.util.logging.Logger;

/**
 * Fail-fast (SPEC §3): проверка настроек безопасности при старте сервиса, а не на первом запросе.
 * Параметры наблюдателя — инъекции: пока {@link JwtVerifier} и {@link PublicPaths} не созданы, событие
 * не обработано. Нет секрета, слабый секрет, не Base64, неверный элемент {@code public-paths} — сервис не стартует.
 * В лог попадают только число и вид паттернов, секрет — никогда.
 */
@ApplicationScoped
public class BankSecurityStartup {

    private static final Logger LOG = Logger.getLogger(BankSecurityStartup.class.getName());

    void onStart(@Observes StartupEvent event, JwtVerifier verifier, PublicPaths publicPaths) {
        LOG.info("bank-security: JWT verification enabled, public paths: " + publicPaths.patterns());
    }
}

