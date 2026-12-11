package com.bank.authorization.repository;

import com.bank.authorization.entity.Audit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AuditRepository extends JpaRepository<Audit, Long> {

    /**
     * Ищет первую запись аудита по entity_id.
     * Использует индекс idx_audit_entity_id — не загружает всю таблицу в память.
     */
    Optional<Audit> findFirstByEntityId(Long entityId);
}


