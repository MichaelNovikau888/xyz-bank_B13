package com.bank.profile.outbox;

import io.quarkus.scheduler.Scheduled;//Cannot resolve symbol 'Scheduled' --red flag
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.eclipse.microprofile.reactive.messaging.Channel;
import org.eclipse.microprofile.reactive.messaging.Emitter;
import org.jboss.logging.Logger;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Публикует неотправленные Outbox-события в Kafka.
 *
 * <p>В Quarkus вместо Spring {@code @Scheduled(fixedDelay)} используется
 * {@code @Scheduled(every = "500ms")} из {@code io.quarkus.scheduler}.
 *
 * <p>SmallRye Reactive Messaging Emitter используется напрямую со строковым payload —
 * JSON уже сериализован при записи в Outbox.
 *
 * <p>Канал {@code outbox-relay-out} → топик задаётся в {@code application.properties}:
 * {@code mp.messaging.outgoing.outbox-relay-out.topic=}. Для аудита это {@code audit.logs},
 * но поскольку topik хранится в самом {@code OutboxEvent}, relay использует
 * Kafka Producer API напрямую через {@code KafkaProducer} вместо фиксированного Emitter.
 */
@ApplicationScoped
public class OutboxRelayScheduler {

    private static final Logger log = Logger.getLogger(OutboxRelayScheduler.class);

    @Inject
    OutboxRepository outboxRepository;

    @Inject
    @Channel("outbox-relay-out")
    Emitter<String> emitter;

    @Scheduled(every = "2s")//Cannot resolve symbol 'Scheduled' --red flag
    @Transactional
    public void relay() {
        List<OutboxEvent> pending = outboxRepository.findPendingEvents();
        if (pending.isEmpty()) return;

        for (OutboxEvent event : pending) {
            try {
                // Канал outbox-relay-out настроен через application.properties.
                // Для маршрутизации по динамическому topic используем OutgoingKafkaRecordMetadata.
                io.smallrye.reactive.messaging.kafka.api.OutgoingKafkaRecordMetadata<String> metadata =
                        io.smallrye.reactive.messaging.kafka.api.OutgoingKafkaRecordMetadata
                                .<String>builder()
                                .withTopic(event.getTopic())
                                .withKey(event.getPartitionKey())
                                .build();

                emitter.send(
                        org.eclipse.microprofile.reactive.messaging.Message.of(event.getPayload())
                                .addMetadata(metadata));

                event.setSentAt(LocalDateTime.now());
                outboxRepository.persist(event);
                log.infof("Outbox: sent id=%d type=%s topic=%s",
                        event.getId(), event.getEventType(), event.getTopic());

            } catch (Exception e) {
                event.setAttempts(event.getAttempts() + 1);
                outboxRepository.persist(event);
                log.errorf("Outbox: failed id=%d attempt=%d err=%s",
                        event.getId(), event.getAttempts(), e.getMessage());
            }
        }
    }
}


