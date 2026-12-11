package com.bank.profile.service;

import com.bank.profile.dto.PagedProfileResponse;
import com.bank.profile.dto.ProfileDto;

public interface ProfileService extends BasicCrudService<ProfileDto> {

    /** Создать пустой профиль без полей (используется при регистрации). */
    ProfileDto createEmpty();

    /**
     * Получить страницу активных профилей (soft delete фильтрует удалённые).
     *
     * @param page номер страницы (0-based)
     * @param size размер страницы (1–100)
     */
    PagedProfileResponse getPage(int page, int size);

    /**
     * Soft delete: помечает профиль как удалённый (устанавливает deleted_at, deleted_by).
     * Связанные данные (AccountDetails, Passport) не затрагиваются.
     * Отправляет событие ProfileDeleted в Kafka.
     *
     * @param id        ID профиля
     * @param deletedBy логин или системный идентификатор актора
     */
    void delete(Long id, String deletedBy);

    /**
     * Восстановление профиля после soft delete.
     * Сбрасывает deleted_at и deleted_by.
     *
     * @param id ID профиля (в том числе удалённого)
     */
    ProfileDto restore(Long id);
}


