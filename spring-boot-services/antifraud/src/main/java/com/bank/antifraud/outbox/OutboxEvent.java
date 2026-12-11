package com.bank.antifraud.outbox;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;

/**
 * Transactional Outbox для antifraud-service.
 *
 * <p>Использует Spring Data JDBC (не JPA) — как и сущность {@code Audit} в этом сервисе.
 *
 * <p>История:
 * <ul>
 *   <li>0.2.0.0 — outbox_events создана для топика suspicious-transfers.result (мёртвый).</li>
 *   <li>0.3.0.0 — deprecated, OutboxRelayScheduler удалён из сервиса.</li>
 *   <li>0.4.0.0 — таблица удалена DROP TABLE.</li>
 *   <li>0.5.0.0 — таблица воссоздана для аудит-событий (топик audit.logs).
 *       Outbox используется только для аудита — антифрод-события не возвращались.</li>
 * </ul>
 */
@Table("outbox_events")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OutboxEvent {

    @Id
    private Long id;

    @Column("topic")
    private String topic;

    @Column("partition_key")
    private String partitionKey;

    @Column("event_type")
    private String eventType;

    @Column("payload")
    private String payload;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("sent_at")
    private LocalDateTime sentAt;

    @Column("attempts")
    private int attempts;
}


