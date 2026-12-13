package com.orchestrator.processor;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;

public record ProcessorConfig(
        @DecimalMin("0.0") @DecimalMax("1.0") double successRate,
        @Min(0) int minLatencyMs,
        @Min(0) int maxLatencyMs,
        @DecimalMin("0.0") @DecimalMax("1.0") double timeoutProbability
) {
    public ProcessorConfig {
        if (maxLatencyMs < minLatencyMs) {
            throw new IllegalArgumentException("maxLatencyMs must be >= minLatencyMs");
        }
    }
}
