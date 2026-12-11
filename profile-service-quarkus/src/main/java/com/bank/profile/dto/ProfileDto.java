package com.bank.profile.dto;
import lombok.Data;
import jakarta.validation.constraints.Email;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

@Data
@Schema(description = "Профиль пользователя банка")
public class ProfileDto {
    @Schema(description = "Уникальный идентификатор профиля", example = "1", readOnly = true)
    private Long id;
    @Schema(description = "Номер телефона в формате +7XXXXXXXXXX", example = "+79161234567")
    private String phoneNumber;
    @Email
    @Schema(description = "Адрес электронной почты (уникальный)", example = "user@example.com")
    private String email;
    @Schema(description = "Имя владельца карты (латиницей)", example = "IVAN PETROV")
    private String nameOnCard;
    @Schema(description = "СНИЛС — страховой номер индивидуального лицевого счёта", example = "12345678901")
    private Long snils;
    @Schema(description = "ИНН — идентификационный номер налогоплательщика", example = "771234567890")
    private Long inn;
    @Schema(description = "Паспортные данные пользователя")
    private PassportDto passport;
}


