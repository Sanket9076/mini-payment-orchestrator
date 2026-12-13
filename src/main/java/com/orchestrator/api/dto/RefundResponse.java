package com.orchestrator.api.dto;

import com.orchestrator.domain.entity.Refund;
import com.orchestrator.domain.enums.RefundStatus;
import java.time.Instant;
import java.util.UUID;

public record RefundResponse(
        UUID id,
        UUID paymentId,
        long amount,
        String currency,
        RefundStatus status,
        String reason,
        String processorReference,
        String failureCode,
        String failureReason,
        Instant createdAt,
        Instant updatedAt
) {
    public static RefundResponse from(Refund r) {
        return new RefundResponse(
                r.getId(),
                r.getPaymentId(),
                r.getAmount(),
                r.getCurrency(),
                r.getStatus(),
                r.getReason(),
                r.getProcessorReference(),
                r.getFailureCode(),
                r.getFailureReason(),
                r.getCreatedAt(),
                r.getUpdatedAt()
        );
    }
}
