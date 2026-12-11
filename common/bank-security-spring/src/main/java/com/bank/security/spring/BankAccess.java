package com.bank.security.spring;

import com.bank.security.AccessDeniedException;
import com.bank.security.AccessKind;
import com.bank.security.AccessPolicy;
import com.bank.security.BankPrincipal;
import com.bank.security.StaffAccessAuditor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Objects;

/**
 * Бин {@code bankAccess}: «можно ли текущему субъекту смотреть данные этого клиента» для SpEL в
 * {@code @PreAuthorize("@bankAccess.selfOrStaff(#profileId)")}. Само решение принимает {@link AccessPolicy} из core.
 *
 * <p>Аудит доступа персонала (SPEC §4.4) делается здесь же: staff читает данные клиента → {@link StaffAccessAuditor}
 * получает {@code action} = HTTP-метод + шаблон пути ({@code GET /api/v1/clients/{profileId}/payments}) и
 * {@code resource} = фактический URI (без query). Доступ клиента к своим данным не аудируется.
 * Если аудитор бросил исключение, оно не глотается: нет записи аудита — нет и доступа (fail-closed).
 */
public class BankAccess {

    private final StaffAccessAuditor auditor;

    public BankAccess(StaffAccessAuditor auditor) {
        this.auditor = Objects.requireNonNull(auditor, "auditor");
    }

    /**
     * Свои данные (USER, {@code profileId} из токена) или любые (staff). Для staff пишет аудит.
     * Нет аутентификации или чужой {@code profileId} у USER → {@code false} (Spring ответит 403, анонимному — 401).
     */
    public boolean selfOrStaff(long profileId) {
        BankPrincipal principal = currentPrincipal();
        if (principal == null) {
            return false;
        }
        AccessKind kind;
        try {
            kind = AccessPolicy.requireSelfOrStaff(principal, profileId);
        } catch (AccessDeniedException e) {
            return false;
        }
        if (kind == AccessKind.STAFF) {
            audit(principal, profileId);
        }
        return true;
    }

    /**
     * Для обращений по id объекта, когда владелец известен только после загрузки: вызывается из сервиса/контроллера
     * после того, как {@code targetProfileId} определён. Для USER ничего не делает.
     */
    public void auditIfStaff(Long targetProfileId) {
        BankPrincipal principal = currentPrincipal();
        if (principal != null && principal.isStaff()) {
            audit(principal, targetProfileId);
        }
    }

    /** Текущий субъект — оператор или администратор. */
    public boolean isStaff() {
        BankPrincipal principal = currentPrincipal();
        return principal != null && principal.isStaff();
    }

    private void audit(BankPrincipal actor, Long targetProfileId) {
        HttpContext http = httpContext();
        auditor.record(actor, http.action(), http.resource(), targetProfileId);
    }

    private static BankPrincipal currentPrincipal() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof BankPrincipal principal) {
            return principal;
        }
        return null;
    }

    private static HttpContext httpContext() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes servletAttributes) {
            HttpServletRequest request = servletAttributes.getRequest();
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            String path = pattern instanceof String text ? text : request.getRequestURI();
            return new HttpContext(request.getMethod() + " " + path, request.getRequestURI());
        }
        return new HttpContext("UNKNOWN", ""); // вызов не из HTTP-запроса
    }

    private record HttpContext(String action, String resource) {
    }
}

