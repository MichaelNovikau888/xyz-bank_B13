package com.bank.report.repository;

import com.bank.report.entity.TransferReport;
import io.quarkus.hibernate.orm.panache.PanacheRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.LocalDate;
import java.util.List;

/**
 * Репозиторий отчётов по переводам.
 *
 * <p>Инкапсулирует все запросы к таблице {@code report.transfer_reports}.
 * Таблица партиционирована по {@code report_date} (RANGE by day).
 *
 * <p>transferType: ACCOUNT / CARD / PHONE.
 * <p>status: CREATED / COMPLETED / BLOCKED / CANCELLED.
 */
@ApplicationScoped
public class TransferReportRepository implements PanacheRepositoryBase<TransferReport, Long> {

    /**
     * Все переводы за конкретный день.
     */
    public List<TransferReport> findByDate(LocalDate date) {
        return list("reportDate", date);
    }

    /**
     * Переводы конкретного клиента за день.
     * Используется в клиентском эндпоинте {@code /client/{id}/transfers/day}.
     */
    public List<TransferReport> findByClientAndDate(Long clientId, LocalDate date) {
        return list("clientId = ?1 AND reportDate = ?2", clientId, date);
    }

    /**
     * Переводы клиента за диапазон дат (неделя / месяц).
     */
    public List<TransferReport> findByClientAndDateRange(Long clientId,
                                                          LocalDate from, LocalDate to) {
        return list("clientId = ?1 AND reportDate >= ?2 AND reportDate <= ?3",
                    clientId, from, to);
    }

    /**
     * Все переводы за диапазон дат — бухгалтерский отчёт.
     */
    public List<TransferReport> findByDateRange(LocalDate from, LocalDate to) {
        return list("reportDate >= ?1 AND reportDate <= ?2", from, to);
    }

    /**
     * Количество переводов за день — для метрик и CSV.
     */
    public long countByDate(LocalDate date) {
        return count("reportDate", date);
    }

    /**
     * Проверка наличия записи по transferId — идемпотентность консьюмера.
     */
    public boolean existsByTransferId(Long transferId) {
        return count("transferId", transferId) > 0;
    }

    /**
     * Переводы по статусу за день — для аналитики (сколько BLOCKED за день).
     */
    public List<TransferReport> findByStatusAndDate(String status, LocalDate date) {
        return list("status = ?1 AND reportDate = ?2", status, date);
    }

    /**
     * Количество переводов по статусу за диапазон — fraud rate в отчёте.
     */
    public long countByStatusAndDateRange(String status, LocalDate from, LocalDate to) {
        return count("status = ?1 AND reportDate >= ?2 AND reportDate <= ?3",
                     status, from, to);
    }
}


