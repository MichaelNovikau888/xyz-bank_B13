package com.bank.profile.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Стандартный ответ об ошибке")
public class ErrorDto {
    @NotNull
    @Schema(description = "Время возникновения ошибки", example = "2024-04-15T14:23:00")
    private LocalDateTime timestamp;
    @NotNull
    @Schema(description = "Сообщение об ошибке", example = "Profile not found with id: 42")
    private String message;

    public static ErrorDto of(String message) {
        return new ErrorDto(LocalDateTime.now(), message);
    }
}


