package com.orchestrator.api.dto;

import com.orchestrator.domain.entity.Payment;
import com.orchestrator.domain.enums.PaymentStatus;
import java.time.Instant;
import java.util.UUID;

public record PaymentResponse(
        UUID id,
        long amount,
        String currency,
        String merchantReference,
        String paymentMethodToken,
        PaymentStatus status,
        long refundedAmount,
        String processorName,
        String processorReference,
        String failureCode,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {
    public static PaymentResponse from(Payment p) {
        return new PaymentResponse(
                p.getId(),
                p.getAmount(),
                p.getCurrency(),
                p.getMerchantReference(),
                p.getPaymentMethodToken(),
                p.getStatus(),
                p.getRefundedAmount(),
                p.getProcessorName(),
                p.getProcessorReference(),
                p.getFailureCode(),
                p.getFailureReason(),
                p.getCreatedAt(),
                p.getUpdatedAt()
        );
    }
}
