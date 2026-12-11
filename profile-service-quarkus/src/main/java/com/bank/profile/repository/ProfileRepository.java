package com.bank.profile.repository;

import com.bank.profile.entity.Profile;
import io.quarkus.hibernate.orm.panache.PanacheRepository;
import io.quarkus.panache.common.Page;
import io.quarkus.panache.common.Sort;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class ProfileRepository implements PanacheRepository<Profile> {

    // ── Поиск по полям (только активные) ─────────────────────────────────────

    public Optional<Profile> findByEmail(String email) {
        return find("email = ?1 AND deletedAt IS NULL", email).firstResultOptional();
    }

    public Optional<Profile> findBySnils(Long snils) {
        return find("snils = ?1 AND deletedAt IS NULL", snils).firstResultOptional();
    }

    public Optional<Profile> findByInn(Long inn) {
        return find("inn = ?1 AND deletedAt IS NULL", inn).firstResultOptional();
    }

    /**
     * Поиск профиля по {@code user_id} (B10): идемпотентность потребителя {@code auth.user.registered}.
     * Без фильтра по {@code deletedAt} — профиль, созданный регистрацией, в обычном сценарии не удаляется,
     * а при гонке/повторе событие должно находить его независимо от статуса удаления.
     */
    public Optional<Profile> findByUserId(Long userId) {
        return find("userId", userId).firstResultOptional();
    }

    // ── Поиск по ID ───────────────────────────────────────────────────────────

    /**
     * Возвращает активный (не удалённый) профиль по ID.
     * Используется во всех бизнес-операциях (get, update, delete, restore).
     */
    public Optional<Profile> findByIdAndNotDeleted(Long id) {
        return find("id = ?1 AND deletedAt IS NULL", id).firstResultOptional();
    }

    /**
     * Возвращает профиль по ID независимо от статуса удаления.
     * Используется только в restore() и административных операциях.
     */
    public Optional<Profile> findByIdIncludingDeleted(Long id) {
        return findByIdOptional(id);
    }

    // ── Список активных профилей с пагинацией ─────────────────────────────────

    /**
     * Возвращает страницу активных профилей.
     *
     * @param page   номер страницы (0-based)
     * @param size   размер страницы (1–100)
     * @return список профилей для запрошенной страницы
     */
    public List<Profile> findAllActive(int page, int size) {
        return find("deletedAt IS NULL", Sort.by("id"))
                .page(Page.of(page, size))
                .list();
    }

    /**
     * Общее количество активных профилей (для расчёта totalPages в PagedResponse).
     */
    public long countActive() {
        return count("deletedAt IS NULL");
    }
}


