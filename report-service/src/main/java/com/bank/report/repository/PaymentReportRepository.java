package com.bank.report.repository;

import com.bank.report.entity.PaymentReport;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDate;
import java.util.List;

/**
 * Репозиторий отчётов по платежам.
 *
 * <p>Инкапсулирует все запросы к таблице {@code report.payment_reports}.
 * Использование отдельного репозитория (а не статических методов entity)
 * позволяет мокировать его в unit-тестах через {@code @InjectMock}.
 *
 * <p>Таблица партиционирована по {@code report_date} (RANGE by day).
 * Все методы фильтрации используют {@code reportDate} — это гарантирует
 * что Postgres направит запрос в нужную партицию (partition pruning).
 */
@ApplicationScoped
public class PaymentReportRepository implements PanacheRepositoryBase<PaymentReport, Long> {

    /**
     * Все платежи за конкретный день (partition pruning по reportDate).
     */
    public List<PaymentReport> findByDate(LocalDate date) {
        return list("reportDate", date);
    }

    /**
     * Платежи конкретного клиента за конкретный день.
     * Используется в клиентском эндпоинте {@code /client/{id}/payments/day}.
     */
    public List<PaymentReport> findByClientAndDate(Long clientId, LocalDate date) {
        return list("clientId = ?1 AND reportDate = ?2", clientId, date);
    }

    /**
     * Платежи клиента за диапазон дат (неделя / месяц).
     * Используется для расчёта сводки {@code PeriodSummaryDto}.
     */
    public List<PaymentReport> findByClientAndDateRange(Long clientId,
                                                         LocalDate from, LocalDate to) {
        return list("clientId = ?1 AND reportDate >= ?2 AND reportDate <= ?3",
                    clientId, from, to);
    }

    /**
     * Все платежи за диапазон дат — бухгалтерский отчёт.
     */
    public List<PaymentReport> findByDateRange(LocalDate from, LocalDate to) {
        return list("reportDate >= ?1 AND reportDate <= ?2", from, to);
    }

    /**
     * Количество платежей за день — для метрик и CSV-заголовка.
     */
    public long countByDate(LocalDate date) {
        return count("reportDate", date);
    }

    /**
     * Проверка наличия записи по paymentId — идемпотентность консьюмера.
     */
    public boolean existsByPaymentId(Long paymentId) {
        return count("paymentId", paymentId) > 0;
    }
}


