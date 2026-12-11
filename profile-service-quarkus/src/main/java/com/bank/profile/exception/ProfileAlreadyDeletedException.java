package com.bank.profile.exception;

/**
 * Бросается при попытке выполнить операцию над уже удалённым профилем
 * (повторный delete, update удалённого и т.п.).
 * Маппится в HTTP 404 через {@link com.bank.profile.handler.GlobalExceptionHandler}.
 */
public class ProfileAlreadyDeletedException extends RuntimeException {

    public final Long profileId;

    public ProfileAlreadyDeletedException(Long profileId) {
        super("Profile id=" + profileId + " has already been deleted");
        this.profileId = profileId;
    }
}


