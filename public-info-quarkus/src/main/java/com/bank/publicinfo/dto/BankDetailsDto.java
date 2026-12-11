package com.bank.publicinfo.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class BankDetailsDto {
    private Long   id;

    /** БИК — 9 цифр, влезает в Long. */
    @NotNull
    private Long   bik;

    /** ИНН юр. лица — 10 цифр, влезает в Long. */
    @NotNull
    private Long   inn;

    /**
     * КПП — 9 символов, может содержать буквы A–Z (для крупных налогоплательщиков).
     * Тип String обязателен: BIGINT не хранит буквенные символы.
     */
    @NotNull
    @Size(min = 9, max = 9, message = "КПП должен содержать ровно 9 символов")
    @Pattern(regexp = "^[0-9]{4}[0-9A-Z]{2}[0-9]{3}$",
             message = "КПП: 4 цифры, 2 цифры/буквы, 3 цифры")
    private String kpp;

    /**
     * Корреспондентский счёт — ровно 20 цифр (≈ 10²⁰).
     * Превышает Long.MAX_VALUE (≈ 9.2×10¹⁸), тип String обязателен.
     */
    @NotNull
    @Size(min = 20, max = 20, message = "Корр. счёт должен содержать ровно 20 цифр")
    @Pattern(regexp = "^[0-9]{20}$", message = "Корр. счёт: только цифры, 20 знаков")
    private String corAccount;

    @Size(max = 180) @NotNull private String city;
    @Size(max = 155) @NotNull private String jointStockCompany;
    @Size(max = 80)  @NotNull private String name;
}


