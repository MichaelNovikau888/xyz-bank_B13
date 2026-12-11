package com.bank.payment.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByClientIdAndIdempotencyKey(String clientId, String idempotencyKey);
    Optional<Payment> findByIdAndClientId(Long id, String clientId);

    /** Платежи одного клиента (SPEC B6: {@code GET /api/v1/clients/{profileId}/payments}). */
    Page<Payment> findByClientId(String clientId, Pageable pageable);

    /** Платежи одного клиента с фильтром по статусу. */
    Page<Payment> findByClientIdAndStatus(String clientId, PaymentStatus status, Pageable pageable);

    /** Gauge-метрика: количество незавершённых платежей */
    long countByStatus(PaymentStatus status);

    /**
     * Бизнес-метрика: зависшие платежи в статусе CREATED старше указанного времени.
     * Алерт: если значение > 0 — платёж завис и не обрабатывается.
     *
     * <p>Prometheus query:
     * {@code payment_pending_over_threshold_count > 0}
     */
    @Query("SELECT COUNT(p) FROM Payment p WHERE p.status = :status AND p.createdAt < :threshold")
    long countByStatusAndCreatedAtBefore(@Param("status") PaymentStatus status,
                                         @Param("threshold") LocalDateTime threshold);

    /**
     * Бизнес-метрика: успешно завершённые платежи — числитель conversion rate.
     * Conversion Rate = completed / (completed + failed + cancelled).
     */
    long countByStatusIn(java.util.List<PaymentStatus> statuses);
}

