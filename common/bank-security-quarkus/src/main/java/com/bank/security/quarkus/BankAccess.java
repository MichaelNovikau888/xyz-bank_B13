package com.bank.security.quarkus;

import com.bank.security.AccessKind;
import com.bank.security.AccessPolicy;
import com.bank.security.BankPrincipal;
import com.bank.security.LoggingStaffAccessAuditor;
import com.bank.security.StaffAccessAuditor;
import com.bank.security.UnauthorizedException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.util.Objects;

/**
 * Программные проверки доступа в коде ресурса (design п. 4): вместо {@code @PreAuthorize} Spring. Решение принимает
 * {@link AccessPolicy} из core; здесь — текущий субъект и аудит доступа персонала (SPEC §4.4).
 *
 * <p>Отказы — исключения core: нет субъекта → {@code UnauthorizedException} (401, не 403), прав не хватает →
 * {@code AccessDeniedException} (403); ответ строит {@link BankSecurityExceptionMapper}.
 *
 * <p>Аудит: staff читает данные клиента → {@link StaffAccessAuditor} получает {@code action} = HTTP-метод + шаблон
 * пути и {@code resource} = фактический URI. Доступ клиента к своим данным не аудируется. <b>Ошибка аудита = нет
 * доступа</b> (fail-closed): исключение аудитора не глотается, а превращается в {@link IllegalStateException}
 * (его не поймает сервисный обработчик {@code IllegalArgumentException} → 400); ответ уходит без данных.
 *
 * <p>Аудитор по умолчанию — {@link LoggingStaffAccessAuditor}. Сервис заменяет его, объявив свой CDI-бин типа
 * {@link StaffAccessAuditor} (образец — {@code OutboxStaffAccessAuditor} в payment-api).
 */
@ApplicationScoped
public class BankAccess {

    private CurrentPrincipal current;
    private Instance<StaffAccessAuditor> auditors;
    private volatile StaffAccessAuditor auditor;

    /** Для клиентского прокси CDI. */
    protected BankAccess() {
    }

    @Inject
    public BankAccess(CurrentPrincipal current, Instance<StaffAccessAuditor> auditors) {
        this.current = Objects.requireNonNull(current, "current");
        this.auditors = Objects.requireNonNull(auditors, "auditors");
    }

    /** Для тестов и ручной сборки. */
    BankAccess(CurrentPrincipal current, StaffAccessAuditor auditor) {
        this.current = Objects.requireNonNull(current, "current");
        this.auditor = Objects.requireNonNull(auditor, "auditor");
    }

    /**
     * Свои данные (USER, {@code profileId} из токена) или любые (staff). Для staff пишет аудит.
     *
     * @return {@link AccessKind#SELF} или {@link AccessKind#STAFF}
     * @throws com.bank.security.UnauthorizedException субъекта нет
     * @throws com.bank.security.AccessDeniedException USER запрашивает чужой профиль, либо роль неподходящая
     */
    public AccessKind requireSelfOrStaff(long profileId) {
        BankPrincipal principal = current.principal();
        AccessKind kind = AccessPolicy.requireSelfOrStaff(principal, profileId);
        if (kind == AccessKind.STAFF) {
            audit(principal, profileId);
        }
        return kind;
    }

    /**
     * Для обращений по id объекта, когда владелец известен только после загрузки: вызывать после того, как
     * {@code targetProfileId} определён, до ответа. Для USER аудит не пишется (его доступ к своим данным проверяет сам
     * ресурс). Как и остальные проверки, без принципала отвечает 401: данные клиента анонимному запросу не отдаются.
     *
     * @throws com.bank.security.UnauthorizedException субъекта нет
     */
    public void auditIfStaff(Long targetProfileId) {
        BankPrincipal principal = current.principal();
        if (principal == null) {
            throw new UnauthorizedException("Authentication required");
        }
        if (principal.isStaff()) {
            audit(principal, targetProfileId);
        }
    }

    /** Оператор или администратор; иначе 401/403. Не аудируется (данных клиента не читает). */
    public void requireStaff() {
        AccessPolicy.requireStaff(current.principal());
    }

    /** Только администратор; иначе 401/403. */
    public void requireAdmin() {
        AccessPolicy.requireAdmin(current.principal());
    }

    private void audit(BankPrincipal actor, Long targetProfileId) {
        StaffAccessAuditor target = auditor();
        try {
            target.record(actor, current.action(), current.resource(), targetProfileId);
        } catch (IllegalStateException e) {
            throw e; // уже «аудит не удался»
        } catch (RuntimeException e) {
            throw new IllegalStateException("Staff access audit failed", e);
        }
    }

    private StaffAccessAuditor auditor() {
        StaffAccessAuditor resolved = auditor;
        if (resolved == null) {
            resolved = auditors.isUnsatisfied() ? new LoggingStaffAccessAuditor() : auditors.get();
            auditor = resolved;
        }
        return resolved;
    }
}

