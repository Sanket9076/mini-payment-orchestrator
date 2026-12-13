package com.orchestrator.api.dto;

import com.orchestrator.domain.entity.PaymentEvent;
import com.orchestrator.domain.enums.PaymentStatus;
import java.time.Instant;
import java.util.UUID;

public record PaymentEventResponse(
        UUID id,
        UUID paymentId,
        PaymentStatus fromStatus,
        PaymentStatus toStatus,
        String reason,
        String metadata,
        Instant createdAt
) {
    public static PaymentEventResponse from(PaymentEvent e) {
        return new PaymentEventResponse(
                e.getId(),
                e.getPaymentId(),
                e.getFromStatus(),
                e.getToStatus(),
                e.getReason(),
                e.getMetadata(),
                e.getCreatedAt()
        );
    }
}
