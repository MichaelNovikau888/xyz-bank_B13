package com.bank.payment.service;

import com.bank.payment.antifraud.AntifraudKafkaProducer;
import com.bank.payment.antifraud.AntifraudRequestEvent;
import com.bank.payment.dto.CreatePaymentRequest;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.event.PaymentCreatedEvent;
import com.bank.payment.exception.PaymentNotFoundException;
import com.bank.payment.history.PaymentEventOutboxHelper;
import com.bank.payment.metrics.PaymentMetrics;
import com.bank.payment.outbox.AuditEvent;
import com.bank.payment.outbox.AuditOutboxHelper;
import com.bank.payment.outbox.OutboxEvent;
import com.bank.payment.outbox.OutboxRepository;
import com.bank.payment.repository.PaymentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Юнит-тест {@link PaymentService}.
 *
 * <p>Сервис пишет события не напрямую в Kafka, а в outbox (в одной транзакции с платежом), поэтому тест
 * проверяет записи в {@link OutboxRepository}, постановку антифрод-проверки, события истории и аудита.
 * Метрики — настоящий {@link PaymentMetrics} на {@link SimpleMeterRegistry}: счётчики можно читать
 * и проверять, а таймер честно выполняет переданный код (мок таймера этого не делает).
 * Конструктор вызывается явно, а не через {@code @InjectMocks}: у сервиса 7 зависимостей.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentService Unit Tests")
class PaymentServiceTest {

    private static final String CLIENT_ID = "CLIENT_123";
    private static final String IDEMPOTENCY_KEY = "idem_test_123";

    @Mock private PaymentRepository paymentRepository;
    @Mock private OutboxRepository outboxRepository;
    @Mock private AntifraudKafkaProducer antifraudProducer;
    @Mock private PaymentEventOutboxHelper paymentEventOutboxHelper;
    @Mock private AuditOutboxHelper auditOutboxHelper;

    private PaymentMetrics metrics;
    private PaymentService paymentService;

    private CreatePaymentRequest validRequest;
    private Payment savedPayment;

    @BeforeEach
    void setUp() {
        metrics = new PaymentMetrics(new SimpleMeterRegistry(), paymentRepository);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

        paymentService = new PaymentService(
                paymentRepository, outboxRepository, objectMapper, metrics,
                antifraudProducer, paymentEventOutboxHelper, auditOutboxHelper);

        validRequest = new CreatePaymentRequest(
                "40817810099910004312", new BigDecimal("10000.00"), "RUB", "Test payment");

        savedPayment = new Payment();
        savedPayment.setId(1L);
        savedPayment.setClientId(CLIENT_ID);
        savedPayment.setIdempotencyKey(IDEMPOTENCY_KEY);
        savedPayment.setRecipientAccount("40817810099910004312");
        savedPayment.setAmount(new BigDecimal("10000.00"));
        savedPayment.setCurrency("RUB");
        savedPayment.setStatus(PaymentStatus.CREATED);
        savedPayment.setCreatedAt(LocalDateTime.now());
    }

    @Test
    @DisplayName("Создание нового платежа — платёж, outbox, антифрод, история, аудит, метрика")
    void createPayment_NewPayment_Success() {
        when(paymentRepository.findByClientIdAndIdempotencyKey(CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.empty());
        when(paymentRepository.save(any(Payment.class))).thenReturn(savedPayment);

        PaymentResponse response = paymentService.createPayment(CLIENT_ID, IDEMPOTENCY_KEY, validRequest);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getAmount()).isEqualByComparingTo(new BigDecimal("10000.00"));
        assertThat(response.getCurrency()).isEqualTo("RUB");
        assertThat(response.getStatus()).isEqualTo("CREATED");

        // платёж сохранён с данными запроса
        ArgumentCaptor<Payment> paymentCaptor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository, times(1)).save(paymentCaptor.capture());
        assertThat(paymentCaptor.getValue().getClientId()).isEqualTo(CLIENT_ID);
        assertThat(paymentCaptor.getValue().getIdempotencyKey()).isEqualTo(IDEMPOTENCY_KEY);
        assertThat(paymentCaptor.getValue().getStatus()).isEqualTo(PaymentStatus.CREATED);

        // событие payment.created ушло в outbox (а не напрямую в Kafka), ключ партиции = id платежа
        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outboxRepository, times(1)).save(outboxCaptor.capture());
        OutboxEvent outbox = outboxCaptor.getValue();
        assertThat(outbox.getTopic()).isEqualTo("payment.created");
        assertThat(outbox.getPartitionKey()).isEqualTo("1");
        assertThat(outbox.getEventType()).isEqualTo("PaymentCreated");
        assertThat(outbox.getPayload()).contains("\"paymentId\":1");

        // антифрод-проверка поставлена в очередь, история и аудит — через свои outbox-помощники
        verify(antifraudProducer, times(1)).enqueueAntifraudCheck(any(AntifraudRequestEvent.class));
        verify(paymentEventOutboxHelper, times(1)).enqueuePaymentCreated(eq("1"), any(PaymentCreatedEvent.class));
        verify(auditOutboxHelper, times(1)).enqueue(eq("1"), eq("PaymentAuditCreated"), any(AuditEvent.class));

        // метрики: создан один платёж в RUB, ошибок нет
        assertThat(metrics.getPaymentCreatedRub().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentFailed().count()).isZero();
        assertThat(metrics.getPaymentProcessingTimer().count()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Идемпотентность — повторный запрос возвращает существующий платёж без побочных эффектов")
    void createPayment_DuplicateIdempotencyKey_ReturnsExisting() {
        when(paymentRepository.findByClientIdAndIdempotencyKey(CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(savedPayment));

        PaymentResponse response = paymentService.createPayment(CLIENT_ID, IDEMPOTENCY_KEY, validRequest);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(1L);

        verify(paymentRepository, never()).save(any(Payment.class));
        verifyNoInteractions(outboxRepository, antifraudProducer, paymentEventOutboxHelper, auditOutboxHelper);

        assertThat(metrics.getIdempotentHits().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentCreatedRub().count()).isZero();
    }

    @Test
    @DisplayName("Гонка — нарушение уникальности возвращает платёж, созданный параллельным запросом")
    void createPayment_RaceCondition_ReturnsExisting() {
        when(paymentRepository.findByClientIdAndIdempotencyKey(CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.empty(), Optional.of(savedPayment));
        when(paymentRepository.save(any(Payment.class)))
                .thenThrow(new DataIntegrityViolationException("uk_client_idempotency"));

        PaymentResponse response = paymentService.createPayment(CLIENT_ID, IDEMPOTENCY_KEY, validRequest);

        assertThat(response.getId()).isEqualTo(1L);
        verifyNoInteractions(outboxRepository, antifraudProducer, paymentEventOutboxHelper, auditOutboxHelper);

        assertThat(metrics.getRaceConditionHits().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentFailed().count()).isZero();
    }

    @Test
    @DisplayName("Валидация — отрицательная сумма выбрасывает исключение")
    void createPayment_NegativeAmount_ThrowsException() {
        CreatePaymentRequest invalidRequest = new CreatePaymentRequest(
                "40817810099910004312", new BigDecimal("-100.00"), "RUB", "Invalid");

        assertThatThrownBy(() -> paymentService.createPayment(CLIENT_ID, "idem_123", invalidRequest))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Amount must be positive");

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(outboxRepository, antifraudProducer, paymentEventOutboxHelper, auditOutboxHelper);

        assertThat(metrics.getPaymentFailed().count()).isEqualTo(1.0);
        assertThat(metrics.getAmountLimitExceeded().count()).isZero();
    }

    @Test
    @DisplayName("Валидация — сумма превышает лимит")
    void createPayment_AmountExceedsLimit_ThrowsException() {
        CreatePaymentRequest invalidRequest = new CreatePaymentRequest(
                "40817810099910004312", new BigDecimal("20000000.00"), "RUB", "Too large");

        assertThatThrownBy(() -> paymentService.createPayment(CLIENT_ID, "idem_123", invalidRequest))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds maximum limit");

        verify(paymentRepository, never()).save(any());
        verifyNoInteractions(outboxRepository);

        assertThat(metrics.getAmountLimitExceeded().count()).isEqualTo(1.0);
        assertThat(metrics.getPaymentFailed().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("Получение статуса платежа — успешно")
    void getPaymentStatus_ExistingPayment_Success() {
        when(paymentRepository.findByIdAndClientId(1L, CLIENT_ID)).thenReturn(Optional.of(savedPayment));

        PaymentResponse response = paymentService.getPaymentStatus(CLIENT_ID, 1L);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Получение статуса — платёж не найден")
    void getPaymentStatus_PaymentNotFound_ThrowsException() {
        when(paymentRepository.findByIdAndClientId(999L, CLIENT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.getPaymentStatus(CLIENT_ID, 999L))
                .isInstanceOf(PaymentNotFoundException.class)
                .hasMessageContaining("Payment not found: 999");
    }

    @Test
    @DisplayName("Получение платежа по idempotency key — успешно")
    void getPaymentByKey_ExistingKey_Success() {
        when(paymentRepository.findByClientIdAndIdempotencyKey(CLIENT_ID, IDEMPOTENCY_KEY))
                .thenReturn(Optional.of(savedPayment));

        PaymentResponse response = paymentService.getPaymentByKey(CLIENT_ID, IDEMPOTENCY_KEY);

        assertThat(response).isNotNull();
        assertThat(response.getId()).isEqualTo(1L);
    }
}
