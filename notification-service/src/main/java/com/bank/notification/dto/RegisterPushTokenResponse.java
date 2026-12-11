package com.bank.notification.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Ответ на успешную регистрацию push-токена.
 */
@Schema(description = "Ответ на успешную регистрацию push-токена")
public class RegisterPushTokenResponse {

    @Schema(description = "Сообщение о результате", example = "Push token registered successfully")
    public String message;
    @Schema(description = "Идентификатор клиента", example = "client-42")
    public String clientId;

    public RegisterPushTokenResponse() {}

    public RegisterPushTokenResponse(String message, String clientId) {
        this.message  = message;
        this.clientId = clientId;
    }
}


