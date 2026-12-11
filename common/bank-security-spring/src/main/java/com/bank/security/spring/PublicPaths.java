package com.bank.security.spring;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Пути, доступные без токена: встроенный список + {@code bank.security.public-paths} (SPEC §8, B2).
 * Один и тот же matcher использует цепочка ({@code permitAll}) и {@link BearerJwtAuthenticationFilter}
 * (на публичных путях заголовок {@code Authorization} игнорируется — просроченный токен не мешает войти заново).
 *
 * <p>Встроенный список: {@code /error}, {@code /v3/api-docs/**}, {@code /swagger-ui/**}, {@code /swagger-ui.html},
 * actuator {@code health} (+ {@code health/**}), {@code info}, {@code prometheus}.
 * Путь actuator берётся из {@code management.endpoints.web.base-path} (по умолчанию {@code /actuator}).
 *
 * <p>Элемент конфигурации: {@code /a/**} (любой метод) или {@code GET:/a/**} (только GET).
 * Неверный элемент — ошибка при старте. Паттерн {@code /**} запрещён: он отменил бы deny-by-default.
 */
public final class PublicPaths implements RequestMatcher {

    static final List<String> BUILT_IN = List.of("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/error");
    private static final List<String> ACTUATOR_SUFFIXES = List.of("/health", "/health/**", "/info", "/prometheus");
    private static final Set<String> HTTP_METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

    private final RequestMatcher delegate;
    private final List<String> patterns;

    private PublicPaths(RequestMatcher delegate, List<String> patterns) {
        this.delegate = delegate;
        this.patterns = Collections.unmodifiableList(patterns);
    }

    /**
     * @param configured         элементы {@code bank.security.public-paths}
     * @param managementBasePath {@code management.endpoints.web.base-path}; {@code null} → {@code /actuator}
     * @throws IllegalArgumentException элемент конфигурации не разобран
     */
    public static PublicPaths of(List<String> configured, String managementBasePath) {
        List<RequestMatcher> matchers = new ArrayList<>();
        List<String> described = new ArrayList<>();

        for (String pattern : BUILT_IN) {
            matchers.add(new AntPathRequestMatcher(pattern));
            described.add(pattern);
        }
        String base = normalizeBase(managementBasePath == null ? "/actuator" : managementBasePath);
        for (String suffix : ACTUATOR_SUFFIXES) {
            String pattern = base + suffix;
            matchers.add(new AntPathRequestMatcher(pattern));
            described.add(pattern);
        }
        if (configured != null) {
            for (String raw : configured) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String entry = raw.trim();
                matchers.add(parse(entry));
                described.add(entry);
            }
        }
        return new PublicPaths(new OrRequestMatcher(matchers), described);
    }

    @Override
    public boolean matches(HttpServletRequest request) {
        return delegate.matches(request);
    }

    /** Паттерны в исходном виде — для диагностики и тестов. */
    public List<String> patterns() {
        return patterns;
    }

    private static RequestMatcher parse(String entry) {
        String method = null;
        String pattern = entry;
        int colon = entry.indexOf(':');
        // «МЕТОД:ПАТТЕРН»; двоеточие внутри паттерна (/a/{id:\d+}) не трогаем: перед ним не только буквы
        if (colon > 0 && entry.substring(0, colon).chars().allMatch(Character::isLetter)) {
            method = entry.substring(0, colon).toUpperCase(Locale.ROOT);
            pattern = entry.substring(colon + 1).trim();
            if (!HTTP_METHODS.contains(method)) {
                throw new IllegalArgumentException(
                        "bank.security.public-paths: unknown HTTP method in entry '" + entry + "'");
            }
        }
        if (!pattern.startsWith("/")) {
            throw new IllegalArgumentException(
                    "bank.security.public-paths: path must start with '/' in entry '" + entry + "'");
        }
        if (pattern.equals("/**")) {
            throw new IllegalArgumentException(
                    "bank.security.public-paths: '/**' would make every endpoint public (entry '" + entry + "')");
        }
        return new AntPathRequestMatcher(pattern, method);
    }

    static String normalizeBase(String base) {
        String result = base == null ? "" : base.trim();
        if (result.isEmpty() || result.equals("/")) {
            return "";
        }
        if (!result.startsWith("/")) {
            result = "/" + result;
        }
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}

