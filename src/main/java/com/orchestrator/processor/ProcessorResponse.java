package com.orchestrator.processor;

public record ProcessorResponse(
        String processorName,
        ProcessorOutcome outcome,
        String processorReference,
        String errorCode,
        String errorMessage,
        long latencyMs
) {
}
