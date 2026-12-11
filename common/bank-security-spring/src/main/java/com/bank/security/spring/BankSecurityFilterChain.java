package com.bank.security.spring;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Цепочка по умолчанию (SPEC §8, B2): stateless, CSRF выключен (токен в заголовке, куки не используются),
 * {@code httpBasic}/{@code formLogin}/{@code logout} выключены, стандартные security-заголовки Spring оставлены.
 * Публичные пути — {@code permitAll}, остальное — {@code anyRequest().authenticated()} (deny by default).
 * Точные правила по ролям задаются в сервисах через {@code @PreAuthorize}.
 *
 * <p>Сервис может заменить цепочку своим бином {@link SecurityFilterChain} — этот бин тогда не создаётся.
 * Своя цепочка должна сама добавить {@link BearerJwtAuthenticationFilter} (бин есть в контексте),
 * {@link BankAuthenticationEntryPoint} и {@link BankAccessDeniedHandler}.
 */
@Configuration(proxyBeanMethods = false)
public class BankSecurityFilterChain {

    @Bean
    @ConditionalOnMissingBean(SecurityFilterChain.class)
    public SecurityFilterChain bankSecurityFilterChain(HttpSecurity http,
                                                       PublicPaths publicPaths,
                                                       BearerJwtAuthenticationFilter jwtFilter,
                                                       BankAuthenticationEntryPoint entryPoint,
                                                       BankAccessDeniedHandler accessDeniedHandler) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(publicPaths).permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}

