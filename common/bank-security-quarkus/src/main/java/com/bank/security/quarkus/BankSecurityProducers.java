package com.bank.security.quarkus;

import com.bank.security.JwtVerifier;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.Config;

/**
 * Бины настроек безопасности. {@code @Singleton}, а не {@code @ApplicationScoped}: {@link JwtVerifier} — final-класс
 * core, клиентский прокси для него не создать. Создаются лениво, поэтому ранний вызов при старте делает
 * {@link BankSecurityStartup} (иначе слабый секрет обнаружился бы только на первом запросе).
 */
@Singleton
public class BankSecurityProducers {

    @Produces
    @Singleton
    public JwtVerifier jwtVerifier(Config config) {
        return new JwtVerifier(BankSecurityConfig.jwtSettings(config));
    }

    @Produces
    @Singleton
    public PublicPaths publicPaths(Config config) {
        return BankSecurityConfig.publicPaths(config);
    }
}

