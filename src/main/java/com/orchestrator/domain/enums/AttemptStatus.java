package com.orchestrator.domain.enums;

import com.orchestrator.processor.ProcessorOutcome;

public enum AttemptStatus {
    PENDING,
    APPROVED,
    SOFT_DECLINE,
    HARD_DECLINE,
    TIMEOUT,
    ERROR_5XX;

    public static AttemptStatus fromOutcome(ProcessorOutcome outcome) {
        return switch (outcome) {
            case APPROVED -> APPROVED;
            case SOFT_DECLINE -> SOFT_DECLINE;
            case HARD_DECLINE -> HARD_DECLINE;
            case TIMEOUT -> TIMEOUT;
            case ERROR_5XX -> ERROR_5XX;
        };
    }
}
