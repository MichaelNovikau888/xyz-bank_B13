package com.bank.payment.metrics;

import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.repository.PaymentRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentMetricsTest {

    private PaymentRepository paymentRepository;
    private MeterRegistry registry;
    private PaymentMetrics metrics;

    @BeforeEach
    void setUp() {
        paymentRepository = mock(PaymentRepository.class);
        // Stub all status queries so Gauge lambdas don't throw on construction
        when(paymentRepository.countByStatus(any(PaymentStatus.class))).thenReturn(0L);
        when(paymentRepository.countByStatusAndCreatedAtBefore(any(), any())).thenReturn(0L);

        registry = new SimpleMeterRegistry();
        metrics  = new PaymentMetrics(registry, paymentRepository);
    }

    // ── recordPaymentCreated ─────────────────────────────────────────────────

    @Test
    void recordPaymentCreated_rub_incrementsRubCounter() {
        metrics.recordPaymentCreated("RUB");

        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(0.0);
        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(0.0);
    }

    @Test
    void recordPaymentCreated_usd_incrementsUsdCounter() {
        metrics.recordPaymentCreated("USD");

        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(0.0);
        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(0.0);
    }

    // Регистр не должен влиять: PaymentMetrics.recordPaymentCreated делает currency.toUpperCase().
    // Раньше тест ждал, что "rub"/"usd" попадут в OTHER, что расходилось с кодом (находка №18).

    @ParameterizedTest
    @ValueSource(strings = {"rub", "Rub"})
    void recordPaymentCreated_lowercaseRub_incrementsRubCounter(String currency) {
        metrics.recordPaymentCreated(currency);

        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(0.0);
        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"usd", "Usd"})
    void recordPaymentCreated_lowercaseUsd_incrementsUsdCounter(String currency) {
        metrics.recordPaymentCreated(currency);

        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(0.0);
        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EUR", "CNY", "GBP", ""})
    void recordPaymentCreated_unknownCurrency_incrementsOtherCounter(String currency) {
        metrics.recordPaymentCreated(currency);

        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(0.0);
        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(0.0);
    }

    @NullSource
    @ParameterizedTest
    void recordPaymentCreated_nullCurrency_incrementsOtherCounter(String currency) {
        metrics.recordPaymentCreated(currency);

        assertThat(metrics.getPaymentCreatedOther().count()).isEqualTo(1.0);
    }

    @Test
    void recordPaymentCreated_multipleCallsAccumulate() {
        metrics.recordPaymentCreated("RUB");
        metrics.recordPaymentCreated("RUB");
        metrics.recordPaymentCreated("USD");

        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(2.0);
        assertThat(metrics.getPaymentCreatedUsd().count()).isEqualTo(1.0);
    }

    // ── Counter wiring sanity ─────────────────────────────────────────────────

    @Test
    void counters_registeredInMeterRegistry() {
        assertThat(registry.find("payment_created_total").tag("currency", "RUB").counter()).isNotNull();
        assertThat(registry.find("payment_created_total").tag("currency", "USD").counter()).isNotNull();
        assertThat(registry.find("payment_created_total").tag("currency", "OTHER").counter()).isNotNull();
        assertThat(registry.find("payment_failed_total").counter()).isNotNull();
        assertThat(registry.find("payment_idempotent_hits_total").counter()).isNotNull();
        assertThat(registry.find("payment_race_condition_total").counter()).isNotNull();
        assertThat(registry.find("payment_amount_limit_exceeded_total").counter()).isNotNull();
    }

    @Test
    void gauges_registeredInMeterRegistry() {
        assertThat(registry.find("payment_pending_count").gauge()).isNotNull();
        assertThat(registry.find("payment_pending_over_threshold_count").gauge()).isNotNull();
        assertThat(registry.find("payment_conversion_rate").gauge()).isNotNull();
    }

    @Test
    void timer_registeredInMeterRegistry() {
        assertThat(registry.find("payment_processing_duration_seconds").timer()).isNotNull();
    }
}
