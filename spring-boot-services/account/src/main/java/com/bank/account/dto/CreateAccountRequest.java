package com.bank.account.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Тело {@code POST /api/v1/clients/{profileId}/accounts} (B7, D6).
 *
 * <p>Намеренно не {@link AccountDto}: там обязателен {@code id}, а {@code save()} с заданным {@code id}
 * перезаписал бы существующий счёт. Здесь {@code id} и {@code profileId} в тело не попадают — {@code id}
 * выдаёт БД, {@code profileId} берётся из пути; {@code negativeBalance} считает сервис. Лишние поля
 * тела (в том числе {@code id}, {@code profileId}) игнорируются.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CreateAccountRequest {

    @NotNull
    @Pattern(regexp = "\\d{20}", message = "Account number must be exactly 20 digits")
    private String accountNumber;

    @NotNull
    private Long passportId;

    @NotNull
    private Long bankDetailsId;

    @NotNull
    private BigDecimal money;
}

