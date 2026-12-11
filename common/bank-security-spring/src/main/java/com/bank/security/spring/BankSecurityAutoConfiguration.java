package com.bank.security.spring;

import com.bank.security.JwtSettings;
import com.bank.security.JwtVerifier;
import com.bank.security.LoggingStaffAccessAuditor;
import com.bank.security.StaffAccessAuditor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.DispatcherServlet;

/**
 * Подключается автоматически (META-INF/spring/…AutoConfiguration.imports): достаточно добавить зависимость
 * {@code bank-security-spring} и настройки {@code bank.security.*}. Работает в servlet-приложениях со
 * Spring MVC и Spring Security.
 *
 * <p>Порядок {@code before = SecurityAutoConfiguration}: наша цепочка регистрируется раньше, и Spring Boot не
 * создаёт свою «по умолчанию» (с генерируемым паролем и формой входа).
 *
 * <p>Секрет не задан или короче 32 байт → {@link JwtSettings} бросает {@link IllegalStateException}, контекст не
 * стартует (fail-fast). Значения по умолчанию у секрета нет.
 */
@AutoConfiguration(before = {SecurityAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({SecurityFilterChain.class, HttpSecurity.class, DispatcherServlet.class})
@EnableConfigurationProperties(BankSecurityProperties.class)
@EnableWebSecurity
// jsr250Enabled: без него @DenyAll/@PermitAll молча игнорируются (SecurityCoverage их засчитывает как «явные»)
@EnableMethodSecurity(jsr250Enabled = true)
@Import(BankSecurityFilterChain.class)
public class BankSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtSettings bankJwtSettings(BankSecurityProperties properties) {
        BankSecurityProperties.Jwt jwt = properties.getJwt();
        return new JwtSettings(jwt.getSecret(), jwt.getIssuer(), jwt.getAudience());
    }

    @Bean
    @ConditionalOnMissingBean
    public JwtVerifier bankJwtVerifier(JwtSettings settings) {
        return new JwtVerifier(settings);
    }

    @Bean
    @ConditionalOnMissingBean
    public PublicPaths bankPublicPaths(BankSecurityProperties properties, Environment environment) {
        return PublicPaths.of(properties.getPublicPaths(),
                environment.getProperty("management.endpoints.web.base-path", "/actuator"));
    }

    @Bean
    @ConditionalOnMissingBean
    public BankAuthenticationEntryPoint bankAuthenticationEntryPoint() {
        return new BankAuthenticationEntryPoint();
    }

    @Bean
    @ConditionalOnMissingBean
    public BankAccessDeniedHandler bankAccessDeniedHandler() {
        return new BankAccessDeniedHandler();
    }

    @Bean
    @ConditionalOnMissingBean
    public BearerJwtAuthenticationFilter bearerJwtAuthenticationFilter(JwtVerifier verifier,
                                                                       BankAuthenticationEntryPoint entryPoint,
                                                                       PublicPaths publicPaths) {
        return new BearerJwtAuthenticationFilter(verifier, entryPoint, publicPaths);
    }

    /**
     * Фильтр-бин Spring Boot иначе зарегистрировал бы ещё и в контейнере сервлетов, вне цепочки безопасности.
     * Он должен работать только внутри {@link SecurityFilterChain}.
     */
    @Bean
    public FilterRegistrationBean<BearerJwtAuthenticationFilter> bearerJwtAuthenticationFilterRegistration(
            BearerJwtAuthenticationFilter filter) {
        FilterRegistrationBean<BearerJwtAuthenticationFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean
    public BankSecurityExceptionAdvice bankSecurityExceptionAdvice() {
        return new BankSecurityExceptionAdvice();
    }

    /** По умолчанию аудит доступа персонала — INFO-лог {@code STAFF_ACCESS}; сервис может добавить outbox. */
    @Bean
    @ConditionalOnMissingBean(StaffAccessAuditor.class)
    public StaffAccessAuditor staffAccessAuditor() {
        return new LoggingStaffAccessAuditor();
    }

    @Bean
    @ConditionalOnMissingBean
    public BankAccess bankAccess(StaffAccessAuditor auditor) {
        return new BankAccess(auditor);
    }

    /**
     * Сервис без {@code UserDetailsService} (payment-api, account) иначе получил бы от Spring Boot встроенного
     * пользователя {@code user} с паролем, который печатается в лог при старте. Вход по паролю здесь не используется,
     * поэтому ставим провайдер-пустышку: он ничего не аутентифицирует. Сервисы с собственным
     * {@code UserDetailsService}/{@code AuthenticationProvider}/{@code AuthenticationManager} (authorization) не затронуты.
     */
    @Bean
    @ConditionalOnMissingBean({UserDetailsService.class, AuthenticationProvider.class, AuthenticationManager.class})
    public AuthenticationProvider bankNoPasswordAuthenticationProvider() {
        return new AuthenticationProvider() {
            @Override
            public Authentication authenticate(Authentication authentication) {
                return null;
            }

            @Override
            public boolean supports(Class<?> authentication) {
                return false;
            }
        };
    }
}

