package com.orchestrator.processor;

import java.util.UUID;

/**
 * Request sent to a payment processor.
 * Includes a stable attemptReference so retries of the exact same attempt are idempotent
 * on the processor side.
 */
public record ProcessorRequest(
        UUID paymentId,
        UUID attemptReference,
        long amount,
        String currency,
        String paymentMethodToken
) {
}
