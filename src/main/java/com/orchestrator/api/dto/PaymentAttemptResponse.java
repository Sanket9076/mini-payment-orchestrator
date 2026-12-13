package com.orchestrator.api.dto;

import com.orchestrator.domain.entity.PaymentAttempt;
import com.orchestrator.domain.enums.AttemptStatus;
import java.time.Instant;
import java.util.UUID;

public record PaymentAttemptResponse(
        UUID id,
        UUID paymentId,
        int attemptNumber,
        UUID attemptReference,
        String processorName,
        AttemptStatus status,
        long latencyMs,
        String errorCode,
        String errorMessage,
        Instant createdAt
) {
    public static PaymentAttemptResponse from(PaymentAttempt a) {
        return new PaymentAttemptResponse(
                a.getId(),
                a.getPaymentId(),
                a.getAttemptNumber(),
                a.getAttemptReference(),
                a.getProcessorName(),
                a.getStatus(),
                a.getLatencyMs(),
                a.getErrorCode(),
                a.getErrorMessage(),
                a.getCreatedAt()
        );
    }
}
