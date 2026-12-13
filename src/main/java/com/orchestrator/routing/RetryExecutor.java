package com.orchestrator.routing;

import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Computes exponential backoff with full jitter for retryable processor failures.
 */
@Component
public class RetryExecutor {

    private final int maxAttemptsPerProcessor;
    private final long baseDelayMs;
    private final long maxDelayMs;

    public RetryExecutor(
            @Value("${orchestrator.resilience.retry.max-attempts-per-processor:2}") int maxAttemptsPerProcessor,
            @Value("${orchestrator.resilience.retry.base-delay-ms:50}") long baseDelayMs,
            @Value("${orchestrator.resilience.retry.max-delay-ms:1000}") long maxDelayMs) {
        this.maxAttemptsPerProcessor = maxAttemptsPerProcessor;
        this.baseDelayMs = baseDelayMs;
        this.maxDelayMs = maxDelayMs;
    }

    public int getMaxAttemptsPerProcessor() {
        return maxAttemptsPerProcessor;
    }

    public long computeBackoffMs(int retryAttemptIndex) {
        if (retryAttemptIndex <= 0 || baseDelayMs <= 0) {
            return 0L;
        }
        long exp = baseDelayMs * (1L << Math.min(retryAttemptIndex - 1, 10));
        long cap = Math.min(maxDelayMs, exp);
        return (cap <= 0) ? 0L : ThreadLocalRandom.current().nextLong(0, cap + 1);
    }

    public void backoffSleep(int retryAttemptIndex) {
        long delayMs = computeBackoffMs(retryAttemptIndex);
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
