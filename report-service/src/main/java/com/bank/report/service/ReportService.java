package com.bank.report.service;

import com.bank.report.dto.PaymentReportDto;
import com.bank.report.dto.PeriodSummaryDto;
import com.bank.report.dto.TransferReportDto;
import com.bank.report.entity.PaymentReport;
import com.bank.report.entity.TransferReport;
import com.bank.report.metrics.ReportMetrics;
import io.agroal.api.AgroalDataSource;
import io.quarkus.agroal.DataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.jboss.logging.Logger;

import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Бизнес-логика формирования отчётности.
 *
 * <h2>Стратегия источников данных (Read/Write Splitting)</h2>
 *
 * <p>Report-service использует два источника данных PostgreSQL:
 *
 * <table border="1">
 *   <tr><th>DataSource</th><th>Назначение</th><th>Используется в</th></tr>
 *   <tr>
 *     <td>{@code dataSource} (primary, порт 5433)</td>
 *     <td><strong>Только запись</strong>. Kafka-консьюмеры сохраняют входящие события через
 *         Hibernate Panache + JTA-транзакцию.</td>
 *     <td>{@code PaymentReportConsumer}, {@code TransferReportConsumer}</td>
 *   </tr>
 *   <tr>
 *     <td>{@code replicaDataSource} (replica, порт 5434)</td>
 *     <td><strong>Только чтение</strong>. Тяжёлые агрегирующие SQL-запросы и CSV-генерация
 *         направляются на реплику, чтобы не блокировать primary под write-нагрузкой.</td>
 *     <td>{@link #generateDailyReportCsv}, {@link #checkPartitionHealth}</td>
 *   </tr>
 * </table>
 *
 * <p><strong>Почему не jOOQ / ClickHouse?</strong><br>
 * Партиционирование PostgreSQL по {@code report_date} (RANGE monthly) обеспечивает
 * достаточную производительность для текущего объёма (до ~10M строк/месяц).
 * При превышении этого порога рекомендуется рассмотреть перенос агрегатов в ClickHouse
 * и чтение через jOOQ DSL (см. ADR-002). Текущий JDBC-подход выбран намеренно как
 * наиболее прозрачный — SQL-запросы видны в коде без ORM-магии.
 *
 * <p><strong>Panache vs raw JDBC:</strong><br>
 * Отчёты за клиента ({@code getClient*}) используют Panache — объём небольшой,
 * JPA-уровень достаточен. CSV-генерация и агрегаты используют raw JDBC через
 * {@code replicaDataSource} — полный контроль над SQL, без N+1 и без JPA Session overhead.
 *
 * <p>Kafka-обработчики вынесены в consumer/ (PaymentReportConsumer, TransferReportConsumer).
 */
@ApplicationScoped
public class ReportService {

    private static final Logger LOG = Logger.getLogger(ReportService.class);
    private static final DateTimeFormatter DATE_FMT  = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter TIME_FMT  = DateTimeFormatter.ofPattern("HH:mm:ss");

    /**
     * Primary datasource (порт 5433). Используется ТОЛЬКО Kafka-консьюмерами через Panache/JTA.
     * Прямые вызовы из ReportService направлены на реплику.
     */
    @Inject AgroalDataSource dataSource;

    /**
     * Replica datasource (порт 5434, read-only).
     * Все тяжёлые читающие запросы: CSV-генерация, агрегаты, health-check партиций.
     * Снижает нагрузку на primary при параллельной write-нагрузке от Kafka-консьюмеров.
     */
    @Inject
    @DataSource("replica")
    AgroalDataSource replicaDataSource;

    @Inject ReportMetrics metrics;

    // ── Клиентский вид: только свои данные ───────────────────────────────────

    /**
     * Платежи клиента за конкретный день.
     * clientId = Profile.id клиента.
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<PaymentReportDto> getClientPaymentsByDay(Long clientId, LocalDate date) {
        validateClientId(clientId);
        return PaymentReport.findByClientAndDate(clientId, date)
                .stream().map(this::toPaymentDto).toList();
    }

    /**
     * Переводы клиента за конкретный день.
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<TransferReportDto> getClientTransfersByDay(Long clientId, LocalDate date) {
        validateClientId(clientId);
        return TransferReport.findByClientAndDate(clientId, date)
                .stream().map(this::toTransferDto).toList();
    }

    /**
     * Сводка клиента за период (день / неделя / месяц).
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public PeriodSummaryDto getClientSummary(Long clientId, LocalDate from, LocalDate to,
                                             String periodLabel) {
        validateClientId(clientId);
        List<PaymentReport>  payments  = PaymentReport.findByClientAndDateRange(clientId, from, to);
        List<TransferReport> transfers = TransferReport.findByClientAndDateRange(clientId, from, to);
        return buildSummary(payments, transfers, periodLabel);
    }

    // ── Бухгалтерский вид: все данные банка ──────────────────────────────────

    /**
     * Все платежи за день (бухгалтерский отчёт).
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<PaymentReportDto> getAllPaymentsByDay(LocalDate date) {
        return PaymentReport.findByDate(date).stream().map(this::toPaymentDto).toList();
    }

    /**
     * Все переводы за день (бухгалтерский отчёт).
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public List<TransferReportDto> getAllTransfersByDay(LocalDate date) {
        return TransferReport.findByDate(date).stream().map(this::toTransferDto).toList();
    }

    /**
     * Сводка по всем клиентам за период (бухгалтерия).
     */
    @Transactional(Transactional.TxType.SUPPORTS)
    public PeriodSummaryDto getBankSummary(LocalDate from, LocalDate to, String periodLabel) {
        List<PaymentReport>  payments  = PaymentReport.findByDateRange(from, to);
        List<TransferReport> transfers = TransferReport.findByDateRange(from, to);
        return buildSummary(payments, transfers, periodLabel);
    }

    // ── Вспомогательные: диапазоны дат ───────────────────────────────────────

    public static LocalDate[] weekRange(LocalDate date) {
        LocalDate start = date.with(DayOfWeek.MONDAY);
        LocalDate end   = date.with(DayOfWeek.SUNDAY);
        return new LocalDate[]{start, end};
    }

    public static LocalDate[] monthRange(LocalDate date) {
        LocalDate start = date.withDayOfMonth(1);
        LocalDate end   = date.withDayOfMonth(date.lengthOfMonth());
        return new LocalDate[]{start, end};
    }

    // ── CSV-генерация (бухгалтерия) ───────────────────────────────────────────

    @Transactional(Transactional.TxType.SUPPORTS)
    public byte[] generateDailyReportCsv(LocalDate date) {
        return metrics.getCsvGenerationTimer().record(() -> {
            try {
                byte[] result = doGenerateCsv(date);
                metrics.getCsvReportsGenerated().increment();
                return result;
            } catch (Exception e) {
                metrics.getCsvReportsFailed().increment();
                LOG.errorf(e, "CSV generation failed for date=%s", date);
                throw new RuntimeException("CSV generation failed", e);
            }
        });
    }

    /**
     * Генерирует CSV через raw JDBC на {@code replicaDataSource}.
     *
     * <p>Принципиально НЕ используем Panache здесь: при объёме 50 000+ строк за день
     * Hibernate загружает все сущности в Persistence Context (N+1 → heap pressure).
     * Raw JDBC с {@code ResultSet} стримит строки без ORM-буферизации.
     * Replica изолирует нагрузку от Kafka-консьюмеров на primary.
     */
    private byte[] doGenerateCsv(LocalDate date) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        String fromDate = date.atStartOfDay().toString();
        String toDate   = date.plusDays(1).atStartOfDay().toString();

        try (PrintWriter w = new PrintWriter(baos);
             Connection conn = replicaDataSource.getConnection()) {

            // ── Заголовок ─────────────────────────────────────────────────────
            w.println("ОТЧЁТ ЗА " + date.format(DATE_FMT));
            w.println("Example Bank");
            w.println();

            // ── Платежи (raw JDBC → replica) ──────────────────────────────────
            w.println("=== ПЛАТЕЖИ ===");
            w.println("№;Платёж ID;Клиент ID;Сумма;Валюта;Статус;Получатель;Дата;Время");
            String paymentSql = """
                SELECT payment_id, client_id, amount, currency, status,
                       recipient_account, created_at
                FROM report.payment_reports
                WHERE report_date = ?
                ORDER BY created_at
                """;
            int row = 1;
            BigDecimal totalPayments = BigDecimal.ZERO;
            int paymentCount = 0;
            try (var ps = conn.prepareStatement(paymentSql)) {
                ps.setObject(1, date);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        BigDecimal amount = rs.getBigDecimal("amount");
                        totalPayments = totalPayments.add(amount);
                        var ts = rs.getTimestamp("created_at").toLocalDateTime();
                        w.printf("%d;%d;%d;%.2f;%s;%s;%s;%s;%s%n",
                                row++,
                                rs.getLong("payment_id"),
                                rs.getLong("client_id"),
                                amount,
                                rs.getString("currency"),
                                translateStatus(rs.getString("status")),
                                orEmpty(rs.getString("recipient_account")),
                                ts.format(DATE_FMT),
                                ts.format(TIME_FMT));
                        paymentCount++;
                    }
                }
            }
            w.printf("Итого платежей: %d%n%n", paymentCount);

            // ── Переводы (raw JDBC → replica) ─────────────────────────────────
            w.println("=== ПЕРЕВОДЫ ===");
            w.println("№;Перевод ID;Клиент ID;Тип;Сумма;Валюта;Статус;Получатель;Дата;Время");
            String transferSql = """
                SELECT transfer_id, client_id, transfer_type, amount, currency,
                       status, recipient_display, occurred_at
                FROM report.transfer_reports
                WHERE report_date = ?
                ORDER BY occurred_at
                """;
            row = 1;
            BigDecimal totalTransfers = BigDecimal.ZERO;
            int transferCount = 0;
            try (var ps = conn.prepareStatement(transferSql)) {
                ps.setObject(1, date);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        BigDecimal amount = rs.getBigDecimal("amount");
                        totalTransfers = totalTransfers.add(amount);
                        var ts = rs.getTimestamp("occurred_at").toLocalDateTime();
                        w.printf("%d;%d;%d;%s;%.2f;%s;%s;%s;%s;%s%n",
                                row++,
                                rs.getLong("transfer_id"),
                                rs.getLong("client_id"),
                                rs.getString("transfer_type"),
                                amount,
                                rs.getString("currency"),
                                translateStatus(rs.getString("status")),
                                orEmpty(rs.getString("recipient_display")),
                                ts.format(DATE_FMT),
                                ts.format(TIME_FMT));
                        transferCount++;
                    }
                }
            }
            w.printf("Итого переводов: %d%n%n", transferCount);

            // ── Итоги ─────────────────────────────────────────────────────────
            w.println("=== ИТОГИ ===");
            w.printf("Всего платежей: %d на сумму %.2f%n", paymentCount, totalPayments);
            w.printf("Всего переводов: %d на сумму %.2f%n", transferCount, totalTransfers);
            w.println("Отчёт сформирован: " + LocalDate.now().format(DATE_FMT));

        } catch (Exception e) {
            LOG.errorf(e, "CSV generation via replicaDataSource failed for date=%s", date);
            throw new RuntimeException("CSV generation failed", e);
        }
        return baos.toByteArray();
    }

    // ── Здоровье партиций ─────────────────────────────────────────────────────

    /**
     * Возвращает список партиций и их размеры.
     * Читает через {@code replicaDataSource} — запрос тяжёлый (pg_total_relation_size),
     * не должен блокировать primary под write-нагрузкой.
     */
    public String checkPartitionHealth() {
        StringBuilder result = new StringBuilder();
        String sql = """
            SELECT tablename,
                   pg_size_pretty(pg_total_relation_size('report.'||tablename)) AS size
            FROM pg_tables
            WHERE schemaname = 'report'
              AND (tablename LIKE 'payment_reports%' OR tablename LIKE 'transfer_reports%')
            ORDER BY tablename DESC
            LIMIT 20
            """;
        // Используем replica: read-only запрос к системным каталогам PostgreSQL
        try (Connection conn = replicaDataSource.getConnection();
             Statement stmt  = conn.createStatement();
             ResultSet rs    = stmt.executeQuery(sql)) {
            while (rs.next()) {
                result.append(rs.getString("tablename"))
                        .append(": ").append(rs.getString("size")).append("\n");
            }
        } catch (Exception e) {
            LOG.error("Failed to check partition health", e);
            return "Error: " + e.getMessage();
        }
        return result.isEmpty() ? "No partitions found" : result.toString();
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private PeriodSummaryDto buildSummary(List<PaymentReport> payments,
                                          List<TransferReport> transfers,
                                          String periodLabel) {
        BigDecimal totalP = payments.stream()
                .map(PaymentReport::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalT = transfers.stream()
                .map(TransferReport::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PeriodSummaryDto(
                payments.size(), transfers.size(), totalP, totalT, "RUB", periodLabel);
    }

    private PaymentReportDto toPaymentDto(PaymentReport p) {
        PaymentReportDto d = new PaymentReportDto();
        d.paymentId        = p.getPaymentId();
        d.amount           = p.getAmount();
        d.currency         = p.getCurrency();
        d.status           = p.getStatus();
        d.recipientAccount = p.getRecipientAccount();
        d.reportDate       = p.getReportDate();
        d.createdAt        = p.getCreatedAt();
        return d;
    }

    private TransferReportDto toTransferDto(TransferReport t) {
        TransferReportDto d = new TransferReportDto();
        d.transferId       = t.getTransferId();
        d.transferType     = t.getTransferType();
        d.status           = t.getStatus();
        d.amount           = t.getAmount();
        d.currency         = t.getCurrency();
        d.recipientDisplay = t.getRecipientDisplay();
        d.reason           = t.getReason();
        d.reportDate       = t.getReportDate();
        d.occurredAt       = t.getOccurredAt();
        return d;
    }

    private String translateStatus(String status) {
        return switch (status != null ? status : "") {
            case "CREATED"    -> "Создан";
            case "PROCESSING" -> "В обработке";
            case "COMPLETED"  -> "Завершён";
            case "FAILED"     -> "Ошибка";
            case "CANCELLED"  -> "Отменён";
            case "BLOCKED"    -> "Заблокирован";
            default           -> status != null ? status : "";
        };
    }

    private String orEmpty(String s) { return s != null ? s : ""; }

    private void validateClientId(Long clientId) {
        if (clientId == null || clientId <= 0)
            throw new IllegalArgumentException("clientId must be a positive Long (= Profile.id)");
    }
}
