package com.bank.account.repository;

import com.bank.account.entity.Audit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AuditRepository extends JpaRepository<Audit, Long> {

    /**
     * Находит последнюю запись аудита для указанной сущности по entity_id.
     *
     * <p>Использует индекс {@code idx_audit_entity_id} (добавлен в Liquibase
     * changelog release-0.3.0.0/add-entity-id-to-audit.xml).
     * Заменяет старый {@code findAll() + regex-поиск} — O(log N) вместо O(N).
     *
     * @param entityId идентификатор сущности (account.id)
     * @return Optional с записью аудита или empty если не найдена
     */
    Optional<Audit> findFirstByEntityId(Long entityId);

}


