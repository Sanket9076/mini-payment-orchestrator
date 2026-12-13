package com.orchestrator.processor;

public enum ProcessorOutcome {
    APPROVED(false),
    SOFT_DECLINE(true),
    HARD_DECLINE(false),
    TIMEOUT(true),
    ERROR_5XX(true);

    private final boolean retryable;

    ProcessorOutcome(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
