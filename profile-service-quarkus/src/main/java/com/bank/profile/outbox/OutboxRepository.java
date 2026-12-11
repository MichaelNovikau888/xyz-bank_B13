package com.bank.profile.outbox;

import io.quarkus.hibernate.orm.panache.PanacheRepository;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;

/**
 * Репозиторий для {@link OutboxEvent}.
 *
 * <p>В Panache JPQL-запросы пишутся без "FROM Entity" — только условие WHERE.
 * LIMIT реализуется через {@code .page(0, 100).list()}.
 */
@ApplicationScoped
public class OutboxRepository implements PanacheRepository<OutboxEvent> {

    /**
     * Возвращает до 100 неотправленных событий, упорядоченных по времени создания.
     * Ограничение защищает от burst при длительном простое брокера.
     */
    public List<OutboxEvent> findPendingEvents() {
        return find("sentAt IS NULL ORDER BY createdAt ASC")
                .page(0, 100)
                .list();
    }
}


