package com.bank.account.mapper;

import com.bank.account.dto.CreditCardDto;
import com.bank.account.dto.CreateCreditCardRequest;
import com.bank.account.entity.CreditCard;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

@Mapper(componentModel = "spring")
public interface CreditCardMapper {

    // ===== DTO =====
    @Mapping(target = "maskedCardNumber",
            source = "cardNumber",
            qualifiedByName = "maskCardNumber")

    // 👇 ЯВНО говорим: НЕ трогать!
    @Mapping(target = "cardholderName", source = "cardholderName")

    CreditCardDto toDto(CreditCard card);


    // ===== ENTITY =====
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "cardNumber", ignore = true)

    // 👇 ВАЖНО: ЯВНО маппим без маски
    @Mapping(target = "cardholderName", source = "cardholderName")

    @Mapping(target = "cvvHash", ignore = true)
    @Mapping(target = "status", constant = "ACTIVE")
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    CreditCard toEntity(CreateCreditCardRequest request);


    // ===== UTIL =====
    @Named("maskCardNumber")
    default String maskCardNumber(String cardNumber) {
        if (cardNumber == null || cardNumber.length() != 16) {
            return "XXXX **** **** XXXX";
        }
        return cardNumber.substring(0, 4) + " **** **** " + cardNumber.substring(12);
    }
}

