package com.bank.authorization.repository;

import com.bank.authorization.entity.User;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByProfileId(Long profileIdLong);

    /** Используется при self-service регистрации для поиска по email. */
    Optional<User> findByEmail(String email);

    /** Проверка уникальности email перед регистрацией. */
    boolean existsByEmail(String email);

    /** Есть ли хотя бы один пользователь с ролью (бутстрап первого администратора). */
    boolean existsByRole(String role);

    // ── Администрирование персонала (B5) ──────────────────────────────────────

    /** Список с фильтром по роли ({@code ROLE_*}); без фильтров — {@code findAll(Pageable)}. */
    Page<User> findByRole(String role, Pageable pageable);

    /** Список с фильтром по статусу. */
    Page<User> findByStatus(String status, Pageable pageable);

    /** Список с фильтром по роли и статусу. */
    Page<User> findByRoleAndStatus(String role, String status, Pageable pageable);

    /**
     * Блокирует строки пользователей с ролью и статусом до конца транзакции (в порядке {@code id}, чтобы две
     * транзакции не зашли в тупик) и возвращает их. Служит и счётчиком «сколько активных администраторов»,
     * и защитой от гонки «два ADMIN одновременно лишают друг друга роли»: вторая транзакция ждёт первую и
     * после её фиксации видит уже изменённый набор.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.role = :role AND u.status = :status ORDER BY u.id")
    List<User> lockAllByRoleAndStatus(@Param("role") String role, @Param("status") String status);

    /**
     * Активация клиента по событию {@code profile.created}: записывает {@code profile_id} и переводит
     * {@code pendingStatus → activeStatus}. Обновление условное и атомарное:
     * строка меняется, только если пользователь ждёт профиль и {@code profile_id} пуст или уже равен
     * присланному — повторная доставка события даёт тот же результат, чужой профиль не перезаписывается,
     * заблокированный пользователь не возвращается в {@code ACTIVE}.
     *
     * @return число изменённых строк (0 — пользователя нет или условие не выполнено)
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE User u SET u.profileId = :profileId, u.status = :activeStatus "
            + "WHERE u.id = :userId AND u.status = :pendingStatus "
            + "AND (u.profileId IS NULL OR u.profileId = :profileId)")
    int activateProfile(@Param("userId") Long userId,
                        @Param("profileId") Long profileId,
                        @Param("pendingStatus") String pendingStatus,
                        @Param("activeStatus") String activeStatus);
}



