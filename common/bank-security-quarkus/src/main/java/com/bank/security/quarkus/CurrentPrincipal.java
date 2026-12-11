package com.bank.security.quarkus;

import com.bank.security.BankPrincipal;
import jakarta.enterprise.context.RequestScoped;

/**
 * Текущий субъект запроса. Заполняется {@link BankJwtFilter}; ресурсы и {@link BankAccess} только читают.
 *
 * <p>{@link #principal()} возвращает {@code null}, если токена нет или он невалиден — это возможно только на
 * публичном пути (на остальных фильтр отвечает 401 до ресурса). Передавайте результат в
 * {@code AccessPolicy.requireRole(...)} из core: он сам бросит {@code UnauthorizedException} (→ 401) на {@code null}.
 */
@RequestScoped
public class CurrentPrincipal {

    private BankPrincipal principal;
    private RequestDescriptor descriptor = RequestDescriptor.UNKNOWN;

    /** Субъект из токена или {@code null} (анонимный запрос на публичном пути). */
    public BankPrincipal principal() {
        return principal;
    }

    /** Служебный метод фильтра: вызывать из кода сервиса не нужно. */
    public void attach(BankPrincipal principal, String action, String resource) {
        this.principal = principal;
        this.descriptor = new RequestDescriptor(action, resource);
    }

    /**
     * HTTP-метод + шаблон пути для аудита доступа персонала. Публичный, а не пакетный: пакетный метод клиентский
     * прокси CDI мог бы не переопределить, и аудит молча получил бы значение по умолчанию.
     */
    public String action() {
        return descriptor.action();
    }

    /** Фактический URI запроса (без query) для аудита. Публичный по той же причине, что и {@link #action()}. */
    public String resource() {
        return descriptor.resource();
    }
}

