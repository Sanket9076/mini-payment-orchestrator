package com.orchestrator.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record CreatePaymentRequest(
        @NotNull(message = "amount is required")
        @Positive(message = "amount must be greater than zero (in minor units)")
        Long amount,

        @NotBlank(message = "currency is required")
        @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO 4217 code")
        String currency,

        @NotBlank(message = "merchantReference is required")
        @Size(max = 128, message = "merchantReference must not exceed 128 characters")
        String merchantReference,

        @NotBlank(message = "paymentMethodToken is required")
        @Size(max = 128, message = "paymentMethodToken must not exceed 128 characters")
        String paymentMethodToken
) {
}
