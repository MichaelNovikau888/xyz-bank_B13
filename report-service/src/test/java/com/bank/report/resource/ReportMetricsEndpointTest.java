package com.bank.report.resource;

import com.bank.report.metrics.ReportMetrics;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;

/**
 * Проверка, что бизнес-метрики report-service отдаются в /q/metrics.
 *
 * <p>Отдельный класс без {@code @InjectMock}: счётчики регистрируются в {@code @PostConstruct}
 * реального {@link ReportMetrics}, а он создаётся лениво — при первом обращении. Поэтому тест
 * сначала обращается к бину, а потом читает /q/metrics.
 */
@QuarkusTest
@DisplayName("ReportMetrics — экспорт в /q/metrics")
class ReportMetricsEndpointTest {

    @Inject ReportMetrics metrics;

    @Test
    @DisplayName("GET /q/metrics → содержит report метрики")
    void metrics_exposed() {
        // обращение к бину запускает @PostConstruct и регистрацию счётчиков
        metrics.getPaymentsStored();

        given().when().get("/q/metrics")
            .then().statusCode(200)
            .body(containsString("report_payments_stored_total"))
            .body(containsString("report_transfers_stored_total"))
            .body(containsString("report_csv_generated_total"));
    }
}
