package com.bank.payment.security;

import com.bank.payment.outbox.OutboxEvent;
import com.bank.payment.outbox.OutboxRepository;
import com.bank.security.BankPrincipal;
import com.bank.security.StaffAccessAuditor;
import com.bank.security.StaffAccessEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;

/**
 * Аудит доступа персонала к данным клиента (SPEC §4.4) для payment-api: заменяет логирующий аудитор
 * из {@code bank-security-spring} (тот — {@code @ConditionalOnMissingBean}).
 *
 * <p>Два следа каждого чтения: (а) INFO-лог с префиксом {@code STAFF_ACCESS}; (б) событие
 * {@link StaffAccessEvent} в существующий outbox сервиса, топик {@code staff.access}, ключ партиции =
 * {@code targetProfileId}. Вручную не вызывается — его дёргает {@code BankAccess}.
 *
 * <p>Fail-closed: если записать в outbox не удалось, исключение уходит наружу и доступ не выдаётся.
 * Бросаем {@link IllegalStateException}, а не {@code IllegalArgumentException}: последнее сервисный
 * advice превратил бы в 400. Формат {@code audit.logs} не затрагивается.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OutboxStaffAccessAuditor implements StaffAccessAuditor {

    static final String TOPIC      = "staff.access";
    static final String EVENT_TYPE = "StaffAccess";

    private final OutboxRepository outboxRepository;
    private final ObjectMapper     objectMapper;

    @Override
    public void record(BankPrincipal actor, String action, String resource, Long targetProfileId) {
        StaffAccessEvent event = StaffAccessEvent.of(actor, action, resource, targetProfileId, Instant.now());

        log.info("STAFF_ACCESS actor={} role={} action={} resource={} targetProfileId={}",
                event.actorUserId(), event.actorRole(), event.action(), event.resource(), event.targetProfileId());

        String payload;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize StaffAccessEvent", e);
        }

        outboxRepository.save(OutboxEvent.builder()
                .topic(TOPIC)
                .partitionKey(targetProfileId == null ? null : targetProfileId.toString())
                .eventType(EVENT_TYPE)
                .payload(payload)
                .createdAt(LocalDateTime.now())
                .attempts(0)
                .build());
    }
}

