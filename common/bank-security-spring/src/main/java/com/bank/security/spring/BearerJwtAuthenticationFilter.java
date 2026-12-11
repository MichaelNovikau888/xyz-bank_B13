package com.bank.security.spring;

import com.bank.security.BankPrincipal;
import com.bank.security.JwtVerifier;
import com.bank.security.UnauthorizedException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Проверяет {@code Authorization: Bearer …} через {@link JwtVerifier} из core (единственная реализация проверки
 * токена для Spring, Quarkus и authorization) и кладёт в {@link SecurityContextHolder} {@link BankAuthentication}.
 *
 * <ul>
 *   <li>Заголовка {@code Bearer} нет — запрос идёт дальше без аутентификации; отказ даст цепочка
 *       ({@code anyRequest().authenticated()} → 401).</li>
 *   <li>Токен есть и валиден — аутентифицирует запрос, в том числе на публичных путях (нужно для методов вроде
 *       {@code @PreAuthorize("hasRole('ADMIN')")} на пути, публичном лишь в смысле «токен не обязателен»).</li>
 *   <li>Токен есть, но невалиден (подпись, срок, iss, aud, typ, роли, profileId): на обычном пути — сразу 401,
 *       дальше запрос не идёт; на публичном пути ({@link PublicPaths}) — не блокирует, запрос идёт дальше анонимно
 *       (иначе клиент с просроченным токеном в заголовке не смог бы вызвать, например, {@code /auth/login}).</li>
 * </ul>
 *
 * <p>{@code chain.doFilter} вызывается вне {@code try/catch}: исключения нижележащего кода (500) не маскируются под 401.
 * Контекст сохраняется и в атрибут запроса — иначе асинхронный диспатч (Callable, DeferredResult) потерял бы его.
 * Токен нигде не логируется.
 */
public class BearerJwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtVerifier verifier;
    private final AuthenticationEntryPoint entryPoint;
    private final RequestMatcher publicPaths;
    private final SecurityContextRepository contextRepository = new RequestAttributeSecurityContextRepository();

    public BearerJwtAuthenticationFilter(JwtVerifier verifier, AuthenticationEntryPoint entryPoint,
                                         RequestMatcher publicPaths) {
        this.verifier = verifier;
        this.entryPoint = entryPoint;
        this.publicPaths = publicPaths;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (!isBearer(header)) {
            chain.doFilter(request, response);
            return;
        }

        BankPrincipal principal;
        try {
            principal = verifier.verify(header);
        } catch (UnauthorizedException e) {
            if (publicPaths.matches(request)) {
                // на публичном пути битый/просроченный токен не блокирует доступ (например, логин)
                chain.doFilter(request, response);
                return;
            }
            SecurityContextHolder.clearContext();
            entryPoint.commence(request, response, new BadCredentialsException("Invalid or expired token"));
            return;
        }

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new BankAuthentication(principal));
        SecurityContextHolder.setContext(context);
        contextRepository.saveContext(context, request, response);

        chain.doFilter(request, response); // вне try/catch
    }

    private static boolean isBearer(String header) {
        return header != null && header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length());
    }
}
