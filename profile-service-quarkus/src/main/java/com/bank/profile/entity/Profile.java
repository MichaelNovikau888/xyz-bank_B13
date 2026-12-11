package com.bank.profile.entity;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDateTime;

@Data
@EqualsAndHashCode(callSuper = false)
@Entity
@Table(name = "profile", schema = "profile",
       indexes = @jakarta.persistence.Index(name = "idx_profile_user_id", columnList = "user_id", unique = true))
public class Profile extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * {@code users.id} в authorization (claim {@code sub} токена для USER). {@code NULL} у профилей,
     * созданных не регистрацией (например, {@code POST /api/profiles} администратором) — см. миграцию B10.
     */
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "phone_number")
    private String phoneNumber;

    @Column(name = "email")
    private String email;

    @Column(name = "name_on_card")
    private String nameOnCard;

    /** СНИЛС — страховой номер индивидуального лицевого счёта */
    @Column(name = "snils")
    private Long snils;

    /** ИНН — идентификационный номер налогоплательщика */
    @Column(name = "inn")
    private Long inn;

    @OneToOne(cascade = CascadeType.ALL, optional = true)
    @JoinColumn(name = "passport_id")
    private Passport passport;

    @OneToOne(cascade = CascadeType.ALL, optional = true)
    @JoinColumn(name = "actual_registration_id")
    private ActualRegistration actualRegistration;

    // ── Soft Delete ────────────────────────────────────────────────────────────

    /**
     * Дата и время soft delete.
     * {@code NULL} — профиль активен.
     * Не-{@code NULL} — профиль удалён; операции GET/getAll не возвращают его.
     * Связанные сущности (AccountDetails, Passport) при этом не трогаются.
     */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /**
     * Логин или системный ID актора, выполнившего soft delete.
     * Заполняется вместе с {@link #deletedAt}.
     */
    @Column(name = "deleted_by", length = 100)
    private String deletedBy;

    /** Возвращает {@code true} если профиль помечен как удалённый. */
    public boolean isDeleted() {
        return deletedAt != null;
    }
}


