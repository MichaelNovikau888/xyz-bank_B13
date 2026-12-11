package com.bank.profile.kafka.consumer;

import com.bank.profile.dto.AccountDetailsDto;
import com.bank.profile.kafka.producer.AccountDetailsProducer;
import com.bank.profile.metrics.ProfileMetrics;
import com.bank.profile.repository.AccountDetailsRepository;
import com.bank.profile.service.AccountDetailsService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.smallrye.common.annotation.Blocking;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.inject.Inject;
import org.eclipse.microprofile.reactive.messaging.Incoming;
import org.jboss.logging.Logger;

/**
 * Kafka-консьюмер операций над AccountDetails.
 *
 * <p>№135 (D19): каналы настроены на {@code StringDeserializer}, поэтому методы с параметром
 * {@link AccountDetailsDto} получали бы ClassCastException. {@code @Incoming}-методы принимают строку,
 * разбирают JSON и вызывают прежние типизированные {@link #create}, {@link #update}, {@link #delete},
 * {@link #get} (тесты вызывают их напрямую). Неразбираемое сообщение пропускается (тело в лог не пишется).
 *
 * Idempotency: проверяем existsById перед CREATE / DELETE.
 * UPDATE идемпотентен по природе, но проверяем существование.
 */
@ApplicationScoped
public class AccountDetailsConsumer {

    private static final Logger log = Logger.getLogger(AccountDetailsConsumer.class);

    @Inject
    AccountDetailsService accountDetailsService;
    @Inject
    AccountDetailsProducer accountDetailsProducer;
    @Inject
    AccountDetailsRepository accountDetailsRepository;
    @Inject
    ProfileMetrics metrics;
    @Inject
    ObjectMapper objectMapper;

    // ── Входные точки Kafka (строка → DTO) ────────────────────────────────────

    @Incoming("account-details-create-in")
    @Blocking
    @ActivateRequestContext
    public void onCreate(String payload) {
        AccountDetailsDto dto = parse(payload, "account.details.create");
        if (dto != null) create(dto);
    }

    @Incoming("account-details-update-in")
    @Blocking
    @ActivateRequestContext
    public void onUpdate(String payload) {
        AccountDetailsDto dto = parse(payload, "account.details.update");
        if (dto != null) update(dto);
    }

    @Incoming("account-details-delete-in")
    @Blocking
    @ActivateRequestContext
    public void onDelete(String payload) {
        AccountDetailsDto dto = parse(payload, "account.details.delete");
        if (dto != null) delete(dto);
    }

    @Incoming("account-details-get-in")
    @Blocking
    @ActivateRequestContext
    public void onGet(String payload) {
        AccountDetailsDto dto = parse(payload, "account.details.get");
        if (dto != null) get(dto);
    }

    // ── Обработка ─────────────────────────────────────────────────────────────

    public void create(AccountDetailsDto dto) {
        log.infof("Kafka [account.details.create] received: id=%d", dto.getId());

        // ── Idempotency: CREATE ──────────────────────────────────────────────
        if (dto.getId() != null && accountDetailsRepository.findByIdOptional(dto.getId()).isPresent()) {
            log.warnf("Idempotency: AccountDetails id=%d already exists, skipping", dto.getId());
            metrics.getAccountDetailsIdempotentSkipped().increment();
            return;
        }
        // ────────────────────────────────────────────────────────────────────

        accountDetailsService.create(dto);
        metrics.getAccountDetailsCreated().increment();
    }

    public void update(AccountDetailsDto dto) {
        log.infof("Kafka [account.details.update] received: id=%d", dto.getId());

        if (dto.getId() == null || accountDetailsRepository.findByIdOptional(dto.getId()).isEmpty()) {
            log.warnf("Idempotency: AccountDetails id=%d not found for update, skipping", dto.getId());
            metrics.getAccountDetailsIdempotentSkipped().increment();
            return;
        }

        accountDetailsService.update(dto.getId(), dto);
        metrics.getAccountDetailsUpdated().increment();
    }

    public void delete(AccountDetailsDto dto) {
        log.infof("Kafka [account.details.delete] received: id=%d", dto.getId());

        // ── Idempotency: DELETE ──────────────────────────────────────────────
        if (dto.getId() == null || accountDetailsRepository.findByIdOptional(dto.getId()).isEmpty()) {
            log.warnf("Idempotency: AccountDetails id=%d already deleted, skipping", dto.getId());
            metrics.getAccountDetailsIdempotentSkipped().increment();
            return;
        }
        // ────────────────────────────────────────────────────────────────────

        accountDetailsService.delete(dto.getId());
        metrics.getAccountDetailsDeleted().increment();
    }

    public void get(AccountDetailsDto dto) {
        log.infof("Kafka [account.details.get] received: id=%d", dto.getId());
        accountDetailsProducer.sendGetResponse(accountDetailsService.get(dto.getId()));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private AccountDetailsDto parse(String payload, String topic) {
        try {
            AccountDetailsDto dto = objectMapper.readValue(payload, AccountDetailsDto.class);
            if (dto == null) {
                log.warnf("%s: пустое сообщение, пропущено", topic);
            }
            return dto;
        } catch (Exception e) {
            log.warnf("%s: не удалось разобрать JSON (%s), сообщение пропущено",
                    topic, e.getClass().getSimpleName());
            return null;
        }
    }
}