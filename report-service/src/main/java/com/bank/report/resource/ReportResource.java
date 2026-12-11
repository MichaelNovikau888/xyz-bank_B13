package com.bank.report.resource;

import com.bank.report.dto.PaymentReportDto;
import com.bank.report.dto.PeriodSummaryDto;
import com.bank.report.dto.TransferReportDto;
import com.bank.report.service.ReportService;
import com.bank.security.quarkus.BankAccess;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeType;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.security.SecurityScheme;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.RestQuery;

import java.time.LocalDate;
import java.util.List;

/**
 * REST API отчётности (SPEC §2, §4; блок B11).
 *
 * <p>Токен проверяет {@code BankJwtFilter} из {@code bank-security-quarkus} до выполнения кода ресурса
 * (нет токена / невалидный → 401). Права — вызовом {@link BankAccess} первой строкой каждого метода:
 * <ul>
 *   <li>{@code /client/{clientId}/...} — {@code requireSelfOrStaff(clientId)}: клиент видит только свои отчёты,
 *       OPERATOR и ADMIN — отчёты любого клиента (чтение персоналом аудируется); чужой клиент → 403.</li>
 *   <li>{@code /bank/...} — {@code requireStaff()}: отчёты по всему банку только у OPERATOR и ADMIN;
 *       USER → 403. Общие отчёты не относятся к одному клиенту, поэтому не аудируются (SPEC §4.4).</li>
 * </ul>
 */
@Path("/api/v1/reports")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Reports", description = "Отчётность по платежам и переводам")
@SecurityScheme(securitySchemeName = "BearerAuth",
        type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
public class ReportResource {

    @Inject ReportService reportService;
    @Inject BankAccess    bankAccess;

    // ═══════════════════════════════════════════════════════════════
    // КЛИЕНТСКИЙ ВИД: свои данные (USER) или любого клиента (OPERATOR, ADMIN)
    // ═══════════════════════════════════════════════════════════════

    @GET @Path("/client/{clientId}/payments/day")
    @Operation(summary = "Платежи клиента за день")
    @SecurityRequirement(name = "BearerAuth")
    public List<PaymentReportDto> clientPaymentsByDay(
            @PathParam("clientId") Long clientId,
            @RestQuery LocalDate date) {
        bankAccess.requireSelfOrStaff(clientId);
        return reportService.getClientPaymentsByDay(clientId,
                date != null ? date : LocalDate.now());
    }

    @GET @Path("/client/{clientId}/transfers/day")
    @Operation(summary = "Переводы клиента за день")
    @SecurityRequirement(name = "BearerAuth")
    public List<TransferReportDto> clientTransfersByDay(
            @PathParam("clientId") Long clientId,
            @RestQuery LocalDate date) {
        bankAccess.requireSelfOrStaff(clientId);
        return reportService.getClientTransfersByDay(clientId,
                date != null ? date : LocalDate.now());
    }

    @GET @Path("/client/{clientId}/summary/day")
    @Operation(summary = "Сводка клиента за день (платежи + переводы)")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto clientSummaryDay(
            @PathParam("clientId") Long clientId,
            @RestQuery LocalDate date) {
        bankAccess.requireSelfOrStaff(clientId);
        LocalDate d = date != null ? date : LocalDate.now();
        return reportService.getClientSummary(clientId, d, d, d.toString());
    }

    @GET @Path("/client/{clientId}/summary/week")
    @Operation(summary = "Сводка клиента за неделю")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto clientSummaryWeek(
            @PathParam("clientId") Long clientId,
            @RestQuery LocalDate date) {
        bankAccess.requireSelfOrStaff(clientId);
        LocalDate d    = date != null ? date : LocalDate.now();
        LocalDate[] range = ReportService.weekRange(d);
        String label = d.getYear() + "-W"
                + String.format("%02d", d.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear()));
        return reportService.getClientSummary(clientId, range[0], range[1], label);
    }

    @GET @Path("/client/{clientId}/summary/month")
    @Operation(summary = "Сводка клиента за месяц")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto clientSummaryMonth(
            @PathParam("clientId") Long clientId,
            @RestQuery LocalDate date) {
        bankAccess.requireSelfOrStaff(clientId);
        LocalDate d    = date != null ? date : LocalDate.now();
        LocalDate[] range = ReportService.monthRange(d);
        String label  = d.getYear() + "-" + String.format("%02d", d.getMonthValue());
        return reportService.getClientSummary(clientId, range[0], range[1], label);
    }

    // ═══════════════════════════════════════════════════════════════
    // БУХГАЛТЕРСКИЙ ВИД: все данные банка (OPERATOR или ADMIN)
    // ═══════════════════════════════════════════════════════════════

    @GET @Path("/bank/payments/day")
    @Operation(summary = "Все платежи за день (бухгалтерия)")
    @SecurityRequirement(name = "BearerAuth")
    public List<PaymentReportDto> bankPaymentsByDay(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        return reportService.getAllPaymentsByDay(date != null ? date : LocalDate.now());
    }

    @GET @Path("/bank/transfers/day")
    @Operation(summary = "Все переводы за день (бухгалтерия)")
    @SecurityRequirement(name = "BearerAuth")
    public List<TransferReportDto> bankTransfersByDay(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        return reportService.getAllTransfersByDay(date != null ? date : LocalDate.now());
    }

    @GET @Path("/bank/summary/day")
    @Operation(summary = "Сводка по банку за день")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto bankSummaryDay(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        LocalDate d = date != null ? date : LocalDate.now();
        return reportService.getBankSummary(d, d, d.toString());
    }

    @GET @Path("/bank/summary/week")
    @Operation(summary = "Сводка по банку за неделю")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto bankSummaryWeek(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        LocalDate d   = date != null ? date : LocalDate.now();
        LocalDate[] r = ReportService.weekRange(d);
        String label  = d.getYear() + "-W"
                + String.format("%02d", d.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear()));
        return reportService.getBankSummary(r[0], r[1], label);
    }

    @GET @Path("/bank/summary/month")
    @Operation(summary = "Сводка по банку за месяц")
    @SecurityRequirement(name = "BearerAuth")
    public PeriodSummaryDto bankSummaryMonth(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        LocalDate d   = date != null ? date : LocalDate.now();
        LocalDate[] r = ReportService.monthRange(d);
        String label  = d.getYear() + "-" + String.format("%02d", d.getMonthValue());
        return reportService.getBankSummary(r[0], r[1], label);
    }

    @GET @Path("/bank/daily")
    @Produces("text/csv")
    @Operation(summary = "CSV-отчёт за день (бухгалтерия)")
    @SecurityRequirement(name = "BearerAuth")
    public Response generateDailyCsv(
            @RestQuery LocalDate date) {
        bankAccess.requireStaff();
        LocalDate d  = date != null ? date : LocalDate.now();
        byte[] csv   = reportService.generateDailyReportCsv(d);
        String fname = "report_" + d + ".csv";
        return Response.ok(csv)
                .header("Content-Disposition", "attachment; filename=\"" + fname + "\"")
                .build();
    }

    @GET @Path("/bank/partitions/health")
    @Produces(MediaType.TEXT_PLAIN)
    @Operation(summary = "Здоровье партиций PostgreSQL")
    @SecurityRequirement(name = "BearerAuth")
    public Response partitionHealth() {
        bankAccess.requireStaff();
        return Response.ok(reportService.checkPartitionHealth()).build();
    }
}