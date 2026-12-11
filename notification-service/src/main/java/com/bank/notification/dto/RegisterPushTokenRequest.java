package com.bank.notification.dto;

import jakarta.validation.constraints.NotBlank;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * Запрос на регистрацию push-токена мобильного устройства.
 * Используется в POST /api/v1/push/register.
 */
@Schema(description = "Запрос на регистрацию FCM push-токена устройства")
public class RegisterPushTokenRequest {

    @NotBlank
    @Schema(description = "Идентификатор клиента (profileId, число)", required = true, example = "42")
    public String clientId;

    @NotBlank
    @Schema(description = "FCM токен устройства", required = true,
            example = "fMPXqFj...FCM_TOKEN_VALUE")
    public String pushToken;

    /** "ios" или "android" */
    @NotBlank
    @Schema(description = "Тип устройства", required = true,
            enumeration = {"ios", "android"}, example = "android")
    public String deviceType;

    public RegisterPushTokenRequest() {}

    public RegisterPushTokenRequest(String clientId, String pushToken, String deviceType) {
        this.clientId   = clientId;
        this.pushToken  = pushToken;
        this.deviceType = deviceType;
    }
}


