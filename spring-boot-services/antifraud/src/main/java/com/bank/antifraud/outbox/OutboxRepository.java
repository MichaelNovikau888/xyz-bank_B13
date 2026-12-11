package com.bank.antifraud.outbox;

import org.springframework.data.jdbc.repository.query.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface OutboxRepository extends CrudRepository<OutboxEvent, Long> {

    /**
     * Возвращает все неотправленные события (sent_at IS NULL), не более 100 за раз.
     * Ограничение защищает от burst при длительном простое брокера.
     */
    @Query("SELECT * FROM outbox_events WHERE sent_at IS NULL ORDER BY created_at LIMIT 100")
    List<OutboxEvent> findPendingEvents();
}


