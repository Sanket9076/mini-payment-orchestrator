package com.orchestrator.api.dto;

import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreateRefundRequest(
        @Positive(message = "amount must be greater than zero (in minor units); omit for full remaining refund")
        Long amount,

        @Size(max = 255, message = "reason must not exceed 255 characters")
        String reason
) {
}
