package com.bank.payment.mapper;

import com.bank.payment.dto.PaymentResponse;
import com.bank.payment.entity.Payment;
import com.bank.payment.entity.PaymentStatus;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

/**
 * MapStruct маппер Payment → PaymentResponse.
 *
 * <p>Payment.status — enum {@link PaymentStatus}, PaymentResponse.status — String.
 * Конвертация через именованный метод {@link #statusToString}.
 */
@Mapper(componentModel = "spring")
public interface PaymentMapper {

    @Mapping(target = "status", source = "status", qualifiedByName = "statusToString")
    PaymentResponse toResponse(Payment payment);

    @Named("statusToString")
    default String statusToString(PaymentStatus status) {
        return status == null ? null : status.name();
    }
}


