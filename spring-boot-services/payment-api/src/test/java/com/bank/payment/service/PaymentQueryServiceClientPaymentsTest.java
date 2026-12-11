package com.bank.payment.service;

import com.bank.payment.dto.PagedResponse;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.exception.PaymentNotFoundException;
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
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit-тесты новых методов PaymentQueryService (B6): платежи одного клиента и платёж по id для персонала.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PaymentQueryService — платежи клиента (B6)")
class PaymentQueryServiceClientPaymentsTest {

    @Mock
    PaymentRepository paymentRepository;

    @Mock
    PaymentMapper paymentMapper;

    @InjectMocks
    PaymentQueryService paymentQueryService;

    @Test
    @DisplayName("без статуса: ищет по clientId = String.valueOf(profileId), статусный запрос не вызывается")
    void getPaymentsOfClient_withoutStatus_queriesByClientId() {
        Payment payment = new Payment();
        Page<Payment> page = new PageImpl<>(List.of(payment), PageRequest.of(1, 5), 11L);
        when(paymentRepository.findByClientId(eq("42"), any(Pageable.class))).thenReturn(page);
        when(paymentMapper.toResponse(payment)).thenReturn(new PaymentResponse());

        PagedResponse<PaymentResponse> result = paymentQueryService.getPaymentsOfClient(42L, null, 1, 5);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(5);
        assertThat(result.getTotalElements()).isEqualTo(11L);
        verify(paymentRepository).findByClientId(eq("42"), any(Pageable.class));
    }

    @Test
    @DisplayName("со статусом: ищет по clientId и статусу")
    void getPaymentsOfClient_withStatus_queriesByClientIdAndStatus() {
        when(paymentRepository.findByClientIdAndStatus(eq("42"), eq(PaymentStatus.FAILED), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        PagedResponse<PaymentResponse> result =
                paymentQueryService.getPaymentsOfClient(42L, PaymentStatus.FAILED, 0, 20);

        assertThat(result.getContent()).isEmpty();
        verify(paymentRepository).findByClientIdAndStatus(eq("42"), eq(PaymentStatus.FAILED), any(Pageable.class));
    }

    @Test
    @DisplayName("сортировка: createdAt DESC, затем id DESC")
    void getPaymentsOfClient_sortsByCreatedAtThenIdDesc() {
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        when(paymentRepository.findByClientId(eq("7"), captor.capture())).thenReturn(new PageImpl<>(List.of()));

        paymentQueryService.getPaymentsOfClient(7L, null, 0, 20);

        Sort sort = captor.getValue().getSort();
        assertThat(sort.getOrderFor("createdAt")).isNotNull();
        assertThat(sort.getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(sort.getOrderFor("id")).isNotNull();
        assertThat(sort.getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    @DisplayName("page < 0 и size вне 1..200 → IllegalArgumentException, в БД не ходим")
    void getPaymentsOfClient_invalidPagination_throwsIAE() {
        assertThatThrownBy(() -> paymentQueryService.getPaymentsOfClient(1L, null, -1, 20))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Page number cannot be negative");
        assertThatThrownBy(() -> paymentQueryService.getPaymentsOfClient(1L, null, 0, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Page size must be between 1 and 200");
        assertThatThrownBy(() -> paymentQueryService.getPaymentsOfClient(1L, null, 0, 201))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(paymentRepository);
    }

    @Test
    @DisplayName("getPayment: найденный платёж маппится в ответ")
    void getPayment_existing_returnsMappedResponse() {
        Payment payment = new Payment();
        PaymentResponse response = new PaymentResponse();
        response.setId(5L);
        when(paymentRepository.findById(5L)).thenReturn(Optional.of(payment));
        when(paymentMapper.toResponse(payment)).thenReturn(response);

        assertThat(paymentQueryService.getPayment(5L)).isSameAs(response);
    }

    @Test
    @DisplayName("getPayment: нет платежа → PaymentNotFoundException")
    void getPayment_missing_throwsNotFound() {
        when(paymentRepository.findById(404L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentQueryService.getPayment(404L))
                .isInstanceOf(PaymentNotFoundException.class)
                .hasMessageContaining("404");
    }
}

