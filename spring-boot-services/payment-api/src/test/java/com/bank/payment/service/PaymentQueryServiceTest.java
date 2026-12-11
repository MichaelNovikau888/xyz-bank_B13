package com.bank.payment.service;

import com.bank.payment.dto.PagedResponse;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.Payment;
import com.bank.payment.mapper.PaymentMapper;
import com.bank.payment.repository.PaymentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты PaymentQueryService.
 * Добавлены в v26 — сервис появился в чате 25, тестов не было.
 */
@ExtendWith(MockitoExtension.class)
class PaymentQueryServiceTest {

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    PaymentMapper paymentMapper;

    @InjectMocks
    PaymentQueryService paymentQueryService;

    // ── Валидация параметров ───────────────────────────────────────────────────

    @Test
    @DisplayName("getAllPayments: page < 0 → IllegalArgumentException")
    void getAllPayments_negativePageThrowsIAE() {
        assertThatThrownBy(() -> paymentQueryService.getAllPayments(-1, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Page number cannot be negative");
    }

    @Test
    @DisplayName("getAllPayments: size = 0 → IllegalArgumentException")
    void getAllPayments_zeroSizeThrowsIAE() {
        assertThatThrownBy(() -> paymentQueryService.getAllPayments(0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Page size must be between 1 and 200");
    }

    @Test
    @DisplayName("getAllPayments: size > 200 → IllegalArgumentException")
    void getAllPayments_sizeOver200ThrowsIAE() {
        assertThatThrownBy(() -> paymentQueryService.getAllPayments(0, 201))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Page size must be between 1 and 200");
    }

    @Test
    @DisplayName("getAllPayments: size = 200 → не выбрасывает")
    void getAllPayments_maxSizeAllowed() {
        Page<Payment> emptyPage = new PageImpl<>(List.of());
        when(paymentRepository.findAll(any(PageRequest.class))).thenReturn(emptyPage);

        PagedResponse<PaymentResponse> result = paymentQueryService.getAllPayments(0, 200);

        assertThat(result).isNotNull();
    }

    // ── Сортировка ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("getAllPayments: запрос к репозиторию содержит сортировку createdAt DESC")
    void getAllPayments_sortsByCreatedAtDesc() {
        Page<Payment> emptyPage = new PageImpl<>(List.of());
        ArgumentCaptor<PageRequest> captor = ArgumentCaptor.forClass(PageRequest.class);
        when(paymentRepository.findAll(captor.capture())).thenReturn(emptyPage);

        paymentQueryService.getAllPayments(0, 20);

        PageRequest captured = captor.getValue();
        Sort.Order order = captured.getSort().getOrderFor("createdAt");
        assertThat(order).isNotNull();
        assertThat(order.getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    // ── Маппинг ───────────────────────────────────────────────────────────────

    @Test
    @DisplayName("getAllPayments: paymentMapper.toResponse() вызывается для каждого элемента страницы")
    void getAllPayments_callsMapperForEachElement() {
        Payment p1 = new Payment();
        Payment p2 = new Payment();
        Page<Payment> page = new PageImpl<>(List.of(p1, p2));
        when(paymentRepository.findAll(any(PageRequest.class))).thenReturn(page);
        when(paymentMapper.toResponse(any(Payment.class))).thenReturn(new PaymentResponse());

        PagedResponse<PaymentResponse> result = paymentQueryService.getAllPayments(0, 20);

        verify(paymentMapper).toResponse(p1);
        verify(paymentMapper).toResponse(p2);
        assertThat(result.getContent()).hasSize(2);
    }

    // ── Пагинация metadata ────────────────────────────────────────────────────

    @Test
    @DisplayName("getAllPayments: PagedResponse содержит корректные page/size/total")
    void getAllPayments_returnsPaginationMetadata() {
        Payment p = new Payment();
        Page<Payment> page = new PageImpl<>(List.of(p), PageRequest.of(2, 10), 55L);
        when(paymentRepository.findAll(any(PageRequest.class))).thenReturn(page);
        when(paymentMapper.toResponse(any(Payment.class))).thenReturn(new PaymentResponse());

        PagedResponse<PaymentResponse> result = paymentQueryService.getAllPayments(2, 10);

        assertThat(result.getPage()).isEqualTo(2);
        assertThat(result.getSize()).isEqualTo(10);
        assertThat(result.getTotalElements()).isEqualTo(55L);
    }
}


