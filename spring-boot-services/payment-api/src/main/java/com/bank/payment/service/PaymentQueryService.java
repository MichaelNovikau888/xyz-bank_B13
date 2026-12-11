package com.bank.payment.service;

import com.bank.payment.dto.PagedResponse;
import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;
import com.bank.payment.exception.PaymentNotFoundException;
import com.bank.payment.mapper.PaymentMapper;
import com.bank.payment.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Сервис запросов на чтение платежей.
 *
 * <p>Отделён от {@link PaymentService} (командный сервис) по принципу CQRS —
 * методы чтения не имеют side effects и могут позднее быть перенаправлены
 * на реплику БД без изменения бизнес-логики.
 *
 * <p>Решение «кому можно смотреть» принимает слой контроллера ({@code @PreAuthorize}); сервис сам
 * права не проверяет: {@link #getAllPayments} и {@link #getPayment} возвращают данные любого клиента
 * и вызываются только для персонала, {@link #getPaymentsOfClient} — только для указанного клиента.
 */
@Service
@RequiredArgsConstructor
public class PaymentQueryService {

    private final PaymentRepository paymentRepository;
    private final PaymentMapper     paymentMapper;

    /**
     * Получить все платежи с пагинацией (для операционистов и администраторов).
     * Сортировка: по createdAt убыванию (новые первые).
     *
     * @param page номер страницы (0-based)
     * @param size размер страницы (1–200)
     */
    public PagedResponse<PaymentResponse> getAllPayments(int page, int size) {
        validatePagination(page, size);

        Page<Payment> paymentPage = paymentRepository.findAll(
                PageRequest.of(page, size, Sort.by("createdAt").descending())
        );

        return toPagedResponse(paymentPage);
    }

    /**
     * Платежи одного клиента, постранично, новые первые; необязательный фильтр по статусу.
     *
     * @param profileId id профиля клиента ({@code client_id} в БД хранится как {@code String.valueOf(profileId)})
     * @param status    статус или {@code null} — все
     * @param page      номер страницы (0-based)
     * @param size      размер страницы (1–200)
     */
    public PagedResponse<PaymentResponse> getPaymentsOfClient(long profileId, PaymentStatus status,
                                                              int page, int size) {
        validatePagination(page, size);

        String clientId = String.valueOf(profileId);
        // id — вторичный ключ: при равных createdAt страницы не «плывут»
        PageRequest pageable = PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));

        Page<Payment> paymentPage = status == null
                ? paymentRepository.findByClientId(clientId, pageable)
                : paymentRepository.findByClientIdAndStatus(clientId, status, pageable);

        return toPagedResponse(paymentPage);
    }

    /**
     * Платёж по id без проверки владельца — только для персонала (контроллер вызывает его после
     * проверки роли и затем пишет аудит чтения чужих данных).
     *
     * @throws PaymentNotFoundException платежа нет
     */
    public PaymentResponse getPayment(Long paymentId) {
        return paymentRepository.findById(paymentId)
                .map(paymentMapper::toResponse)
                .orElseThrow(() -> new PaymentNotFoundException(paymentId));
    }

    private PagedResponse<PaymentResponse> toPagedResponse(Page<Payment> paymentPage) {
        List<PaymentResponse> dtos = paymentPage.getContent().stream()
                .map(paymentMapper::toResponse)
                .toList();

        return new PagedResponse<>(
                dtos,
                paymentPage.getNumber(),
                paymentPage.getSize(),
                paymentPage.getTotalElements()
        );
    }

    private void validatePagination(int page, int size) {
        if (page < 0) {
            throw new IllegalArgumentException("Page number cannot be negative");
        }
        if (size < 1 || size > 200) {
            throw new IllegalArgumentException("Page size must be between 1 and 200");
        }
    }
}

